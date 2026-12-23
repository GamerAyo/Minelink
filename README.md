# MineLink v9

MineLink is a Minecraft client-side remote-play streaming mod. v9 keeps the project focused on streaming and remote controls.

## v9 changes
- Minecraft-inspired dark deepslate/grass visual theme for the web controller.
- Refined connection screen, buttons, settings panel, and floating chat overlay styling.
- Chat overlay now uses a guarded open/close/send state, mirrors draft edits to the Minecraft chat input, clears stale drafts on close/disconnect, and prevents duplicate submit handling.
- Existing mouse, keyboard, touch, controller, streaming, and connection features are retained.

## Build
Use the included GitHub Actions workflow. A successful build verifies compilation only; test remote chat, GUI mouse clicks/drags/scrolling, and streaming in a real Minecraft session before treating the release as verified.
