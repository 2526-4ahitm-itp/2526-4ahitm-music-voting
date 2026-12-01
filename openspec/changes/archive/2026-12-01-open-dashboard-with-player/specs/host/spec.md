## MODIFIED Requirements

### Requirement: Host Setup Ends with a Go-Live Step
After the blocklist setup page, the web host flow MUST end with the step "Deine Party ist bereit", which MUST:
- explain in one sentence that the player belongs on the device at the TV,
- offer "Player auf diesem Gerät öffnen" (see "Opening the Player Also Opens the Dashboard") and below it "Player auf anderem Gerät öffnen" (see "Go-Live Step Explains a Separate TV Device"),
- show the "Voting-PIN" so the host can share it,
- offer "Zum Dashboard", which navigates to the host dashboard,
- show "Party ist live 🎉" once a player has registered as the playback device.

#### Scenario: Host finishes setup on the same device
- GIVEN the host has completed the blocklist setup page
- WHEN the go-live step loads
- THEN "Deine Party ist bereit", the explanation, the button "Player auf diesem Gerät öffnen", the separate-device instructions and the "Voting-PIN" are shown
- WHEN a player on another device registers as the playback device
- THEN "Party ist live 🎉" is shown
- AND "Zum Dashboard" navigates to the host dashboard

## ADDED Requirements

### Requirement: Opening the Player Also Opens the Dashboard
For every provider, "Player auf diesem Gerät öffnen" in the go-live step MUST show the player in this tab and MUST open the host dashboard in a new tab, so player and dashboard are separate tabs. In a local folder party only this tab can read the chosen folder without asking again, so the player MUST NOT move to the new tab. If the browser blocks the new tab, the player MUST still open.

#### Scenario: Player and dashboard open as separate tabs
- GIVEN a party at the go-live step "Deine Party ist bereit"
- WHEN the host clicks "Player auf diesem Gerät öffnen"
- THEN this tab shows the player
- AND the host dashboard opens in a new tab

#### Scenario: Local folder stays readable
- GIVEN a local folder party at the go-live step
- WHEN the host clicks "Player auf diesem Gerät öffnen"
- THEN the player in this tab plays without asking for the folder again

#### Scenario: New tab is blocked
- GIVEN the browser blocks opening a new tab
- WHEN the host clicks "Player auf diesem Gerät öffnen"
- THEN this tab still shows the player
