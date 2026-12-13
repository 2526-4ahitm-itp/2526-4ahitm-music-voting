package at.htl.endpoints;

import at.htl.domain.*;
import at.htl.service.PartyService;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.util.LinkedHashMap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Map;

/** Creating, joining and ending parties ({@code /api/party}). */
@Path("/party")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class PartyResource {

    @Inject
    PartyRegistry partyRegistry;

    @Inject
    PartyService partyService;

    @ConfigProperty(name = "musicvoting.join.base-url", defaultValue = "http://localhost:4200/join")
    String joinBaseUrl;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * Creates a party for {@code {provider}} ({@code spotify} or {@code local}) and answers with
     * its id, the guest PIN, the host PIN and the join URL. Anyone may create a party; the host
     * PIN in the answer is the host's key for all host-only calls.
     */
    @POST
    @Transactional
    public Response create(Map<String, String> body) {
        if (body == null || body.get("provider") == null) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Missing provider")).build();
        }
        ProviderKind providerKind;
        try {
            providerKind = ProviderKind.valueOf(body.get("provider").toUpperCase());
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Invalid provider: must be 'spotify', 'youtube' or 'local'")).build();
        }

        String[] pins = generatePinPair();
        if (pins == null) {
            return Response.status(503)
                    .entity(Map.of("error", "Could not generate unique PINs — please retry")).build();
        }
        String pin = pins[0];
        String hostPin = pins[1];

        PartyId partyId = PartyId.newRandom();

        PartyEntity entity = new PartyEntity();
        entity.id = partyId.value();
        entity.providerKind = providerKind.name();
        entity.createdAt = OffsetDateTime.now();
        entity.pin = pin;
        entity.hostPin = hostPin;
        entity.persist();

        Party party = new Party(partyId, providerKind, pin, hostPin);
        partyRegistry.register(party);

        String joinUrl = joinBaseUrl + "/" + pin;
        return Response.status(Response.Status.CREATED)
                .entity(Map.of("id", partyId.value(), "pin", pin, "hostPin", hostPin, "joinUrl", joinUrl))
                .build();
    }

    /** Host only: ends the party (see {@link PartyService#endParty}). */
    @DELETE
    @Path("/{id}")
    @Transactional
    @HostOnly
    public Response end(@PathParam("id") String id) {
        PartyId partyId = PartyId.of(id);
        partyRegistry.find(partyId)
                .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));

        partyService.endParty(partyId);

        return Response.noContent().build();
    }

    /**
     * Host only: sets the playlist the auto-refill takes songs from first; an empty
     * {@code playlistId} removes it.
     */
    @PUT
    @Path("/{id}/default-playlist")
    @Transactional
    @HostOnly
    public Response setDefaultPlaylist(@PathParam("id") String id, Map<String, String> body) {
        Party party = partyRegistry.findById(id)
                .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));

        String playlistId = body == null ? null : body.get("playlistId");
        if (playlistId != null && playlistId.isBlank()) {
            playlistId = null;
        }

        PartyEntity entity = PartyEntity.findById(id);
        if (entity == null) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        entity.defaultPlaylistId = playlistId;
        entity.persist();

        party.setDefaultPlaylistId(playlistId);

        return Response.ok(Map.of("defaultPlaylistId", playlistId == null ? "" : playlistId)).build();
    }

    /**
     * Guest join by PIN (typed code or QR link): answers with the party id, 404 if no running
     * party has this PIN.
     */
    @GET
    @Path("/join/{pin}")
    public Response join(@PathParam("pin") String pin) {
        return partyRegistry.findByPin(pin)
                .map(party -> Response.ok(Map.of("id", party.id().value())).build())
                .orElse(Response.status(Response.Status.NOT_FOUND).build());
    }

    /**
     * The host opens the party on another device with the host PIN; answers with the party id
     * and the guest PIN.
     */
    @GET
    @Path("/host-join/{hostPin}")
    public Response hostJoin(@PathParam("hostPin") String hostPin) {
        return partyRegistry.findByHostPin(hostPin)
                .map(party -> Response.ok(Map.of("id", party.id().value(), "guestPin", party.pin())).build())
                .orElse(Response.status(Response.Status.NOT_FOUND).build());
    }

    /** Basic data of a running party: id, guest PIN, provider and host PIN. */
    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id) {
        PartyEntity entity = PartyEntity.find("id = ?1 and endedAt is null", id).firstResult();
        if (entity == null) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        var result = new LinkedHashMap<String, String>();
        result.put("id", entity.id);
        result.put("pin", entity.pin);
        // Lets the TV player and the host views pick the Spotify or the local folder path.
        result.put("provider", entity.providerKind == null ? null : entity.providerKind.toLowerCase(java.util.Locale.ROOT));
        if (entity.hostPin != null) {
            result.put("hostPin", entity.hostPin);
        }
        return Response.ok(result).build();
    }

    /** QR code (PNG, 300 x 300) with the join URL, shown on the TV so guests can scan it. */
    @GET
    @Path("/{id}/qr")
    @Produces("image/png")
    public Response qr(@PathParam("id") String id) {
        Party party = partyRegistry.findById(id)
                .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));

        String joinUrl = joinBaseUrl + "/" + party.pin();
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix bitMatrix = writer.encode(joinUrl, BarcodeFormat.QR_CODE, 300, 300);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(bitMatrix, "PNG", out);
            return Response.ok(out.toByteArray()).type("image/png").build();
        } catch (WriterException | IOException e) {
            return Response.serverError()
                    .entity(Map.of("error", "QR-Code konnte nicht generiert werden")).build();
        }
    }

    private String[] generatePinPair() {
        for (int attempt = 0; attempt < 20; attempt++) {
            String guestPin = String.format("%05d", SECURE_RANDOM.nextInt(100_000));
            String hostPin  = String.format("%05d", SECURE_RANDOM.nextInt(100_000));
            if (guestPin.equals(hostPin)) continue;
            if (PartyEntity.findByPin(guestPin).isPresent()) continue;
            if (PartyEntity.findByHostPin(hostPin).isPresent()) continue;
            return new String[]{guestPin, hostPin};
        }
        return null;
    }
}
