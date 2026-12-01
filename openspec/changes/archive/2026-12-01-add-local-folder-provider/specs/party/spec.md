## MODIFIED Requirements

### Requirement: Party Created via Explicit API Call
The system MUST expose `POST /api/party` to create a party. The request MUST include the chosen provider (`spotify`, `youtube` or `local`). The response MUST include the party ID, 5-digit numeric guest PIN, 5-digit numeric host PIN, and join URL. Both PINs MUST be persisted to the database before the response is returned.

#### Scenario: Host creates a party via API
- GIVEN a host sends `POST /api/party` with `{"provider": "spotify"}`
- WHEN the request is processed
- THEN the response contains `id`, `pin`, `hostPin` (both 5-digit numeric strings), and `joinUrl`
- AND the party row exists in the database with the given ID, provider, and both PINs
- AND `pin` and `hostPin` are different values

#### Scenario: Host creates a local folder party via API
- GIVEN a host sends `POST /api/party` with `{"provider": "local"}`
- WHEN the request is processed
- THEN the response contains `id`, `pin`, `hostPin` and `joinUrl`
- AND the party is stored with the provider `local`
- AND no provider login is required for this party

#### Scenario: Both PINs are unique among active parties
- GIVEN active parties already hold certain guest and host PINs
- WHEN a new party is created
- THEN the system retries until both a unique guest PIN and a unique host PIN are produced
- AND neither PIN collides with any active party's guest or host PIN
