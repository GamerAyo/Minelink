# MineLink
Remote play your own Minecraft 26.3 (Java, Fabric, Windows) from a phone or browser.

## Setup
1. Create a public GitHub repository and upload everything in this folder, including `.github`.
2. Repository Settings > Pages > Deploy from a branch > main, / (root) > Save.
3. Actions tab > Build mod > wait for the green check > download `minelink-mod`.
4. Unzip it and put the .jar (and Fabric API) in `%appdata%\.minecraft\mods`.

## Play
In a world, type `/minelink` > Start hosting. Scan the QR code or type the code on the site, then press Approve.
`/minelink` also has Kick and Stop hosting.

## Limits
- No sound and no typing in chat.
- The viewer can't use game menus. Clicks work only in inventories, chests, crafting and the death screen.
- Custom buttons press keys that are bound under Options > Controls (not F3 combos).
- Some networks need a TURN relay, which is not included.
