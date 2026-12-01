## REMOVED Requirements

### Requirement: Only Supported Providers Are Selectable
**Reason**: Its only scenario "Only Spotify can be chosen" is no longer true: a local folder is now a second selectable provider.
**Migration**: Replaced by "Selectable Music Providers" below, which keeps every rule and adds "Lokaler Ordner".

## ADDED Requirements

### Requirement: Selectable Music Providers
The "Party erstellen" page MUST offer only music providers that the web host flow fully supports as selectable options. Spotify MUST be selectable, together with the note "Du brauchst Spotify Premium." "Lokaler Ordner" MUST be selectable, together with the note "Musik von deinem Computer – ohne Spotify." YouTube MUST be shown as a disabled option labelled "YouTube (bald verfügbar)" that cannot be selected. "Amazon Music" MUST NOT be shown.

#### Scenario: Spotify and local folder can be chosen
- GIVEN the host opens "Party erstellen"
- WHEN the host looks at the provider choice
- THEN Spotify is selectable with the note "Du brauchst Spotify Premium."
- AND "Lokaler Ordner" is selectable with the note "Musik von deinem Computer – ohne Spotify."
- AND "YouTube (bald verfügbar)" is shown but disabled
- AND "Amazon Music" is not shown

#### Scenario: Choosing a local folder leads to the folder step
- GIVEN the host selects "Lokaler Ordner" and creates the party
- WHEN the party has been created
- THEN the host continues to "Musikordner wählen" instead of the Spotify login
