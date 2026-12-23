# MineLink
Remote play your own Minecraft 26.3 (Java, Fabric, Windows) from a phone or browser.

## Setup
1. Create a public GitHub repository and upload everything in this folder, including `.github`.
2. Repository Settings > Pages > Deploy from a branch > main, / (root) > Save.
3. Actions tab > Build mod > wait for the green check > download `minelink-mod`.
4. Unzip it and put the .jar (and Fabric API) in `%appdata%\.minecraft\mods`.

## Play
In a world, type `/minelink` > Start hosting. Scan the QR code or type the code on the site, then press Approve.
`/minelink` also has Kick, New code and Stop hosting.
Up to 4 approved people can join with one code; they share control of the same player.
The code stays the same, even after restarting, until you press New code.

## Limits
- Settings: quality presets, look speed, button size and opacity, sticky sneak/mine, shift-click, ping/FPS, typing into menu text boxes. Chat opens the real Minecraft chat input and mirrors typing live; Enter sends and Escape closes.
- Controllers work through the browser. Push the joystick fully forward to sprint.
- No sound.
- The viewer can move a virtual mouse over Minecraft screens, hover, left/middle/right click, hold, drag, and scroll. This controls Minecraft GUI screens only, not the host operating system desktop. Some sensitive screens that can open external links or folders are blocked.
- Chat messages are sent under your name. Commands are blocked.
- Host from the MineLink button on the title screen or pause menu.
- Custom buttons press keys that are bound under Options > Controls (not F3 combos).
- Some networks need a TURN relay, which is not included.
