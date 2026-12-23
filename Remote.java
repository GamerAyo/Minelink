package minelink;

import com.google.gson.*;
import com.mojang.blaze3d.platform.InputConstants;
import minelink.mixin.MouseAccessor;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import java.util.*;

/**
 * Turns viewer messages into Minecraft actions. Nothing here touches the operating system.
 * Remote clicks only work in inventory-type and death screens, never in menus or chat.
 */
final class Remote {
    /** Screens that can open web links or folders on the PC. The viewer can only back out of these. */
    private static final Set<String> BLOCKED = Set.of("ConfirmLinkScreen", "PackSelectionScreen", "EditWorldScreen",
        "ChatScreen", "TelemetryInfoScreen", "DisconnectedScreen", "MineLinkScreen");
    private static long lastChat;

    private static final Set<InputConstants.Key> held = new HashSet<>();
    private static final Set<KeyMapping> actions = new HashSet<>();
    private static double lastX, lastY;
    private static int button = -1;
    static volatile long lastSeen;

    static void receive(String uid, String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            Session s = MineLink.session;
            if (s == null || !s.isViewer(uid)) return;
            try {
                handle(mc, JsonParser.parseString(text).getAsJsonObject());
            } catch (Exception e) {
                MineLink.LOG.warn("Bad input: {}", e.getMessage());
            }
        });
    }

    private static boolean usable(Screen s) {
        if (s == null) return false;
        for (Class<?> c = s.getClass(); c != Screen.class; c = c.getSuperclass())
            if (BLOCKED.contains(c.getSimpleName()) || c.getSimpleName().startsWith("Realms")) return false;
        return true;
    }

    private static KeyMapping action(Minecraft mc, String a) {
        var o = mc.options;
        return switch (a) {
            case "forward" -> o.keyUp;
            case "back" -> o.keyDown;
            case "left" -> o.keyLeft;
            case "right" -> o.keyRight;
            case "jump" -> o.keyJump;
            case "sneak" -> o.keyShift;
            case "sprint" -> o.keySprint;
            case "attack" -> o.keyAttack;
            case "use" -> o.keyUse;
            case "inventory" -> o.keyInventory;
            case "drop" -> o.keyDrop;
            case "swap" -> o.keySwapOffhand;
            default -> a.matches("slot[1-9]") ? o.keyHotbarSlots[a.charAt(4) - '1'] : null;
        };
    }

    private static void handle(Minecraft mc, JsonObject m) {
        lastSeen = System.currentTimeMillis();
        String type = m.get("t").getAsString();
        if (type.equals("ping")) return;
        if (type.equals("release")) { release(); return; }
        if (type.equals("q")) {
            Session s = MineLink.session;
            s.maxWidth = (int) Math.max(480, Math.min(1600, m.get("w").getAsDouble()));
            s.fps = (int) Math.max(15, Math.min(60, m.get("f").getAsDouble()));
            return;
        }
        if (type.equals("chatopen")) {
            if (mc.player == null) return;
            mc.gui.setScreen(new ChatScreen(""));
            return;
        }
        if (type.equals("chatinput")) {
            Screen active = mc.gui.screen();
            if (active instanceof ChatScreen && active.getFocused() instanceof EditBox box) {
                String value = m.has("s") ? m.get("s").getAsString() : "";
                if (value.length() <= 256 && !value.startsWith("/")) box.setValue(value);
            }
            return;
        }
        if (type.equals("chatclose")) {
            if (mc.gui.screen() instanceof ChatScreen chat) chat.onClose();
            return;
        }
        if (type.equals("chatsend") || type.equals("chat")) {
            String value = m.get("s").getAsString().replaceAll("[\\p{Cntrl}\u00a7]", "").trim();
            if (mc.player == null || value.isEmpty() || value.startsWith("/") || value.length() > 256) return;
            if (System.currentTimeMillis() - lastChat < 1000) return;
            lastChat = System.currentTimeMillis();
            mc.player.connection.sendChat(value);
            if (mc.gui.screen() instanceof ChatScreen chat) chat.onClose();
            return;
        }
        Screen screen = mc.gui.screen();
        if (type.equals("text") || type.equals("erase")) {
            // Only the focused text box of an allowed menu. Chat is never allowed.
            if (usable(screen) && screen.getFocused() instanceof EditBox box) {
                if (type.equals("erase")) box.deleteChars(-1);
                else box.insertText(m.get("s").getAsString());
            }
            return;
        }
        if (type.equals("k") && m.get("k").getAsString().equals("key.keyboard.escape")) {
            if (m.get("d").getAsInt() != 1) return;
            if (screen != null) screen.onClose();
            else if (mc.player != null) mc.gui.setScreen(new PauseScreen(true));
            return;
        }
        if (screen instanceof MineLinkScreen) return;
        int mods = m.has("s") && type.equals("mouse") ? 1 : 0; // 1 = shift
        if (mc.player == null && !type.equals("mouse") && !type.equals("scroll")) return;
        boolean down = m.has("d") && m.get("d").getAsInt() == 1;
        switch (type) {
            case "a" -> {
                KeyMapping k = action(mc, m.get("a").getAsString());
                if (k == null) return;
                if (screen != null) {
                    if (down && k == mc.options.keyInventory && usable(screen)) screen.onClose();
                    if (down) return;
                }
                k.setDown(down);
                if (down) { actions.add(k); KeyMapping.click(InputConstants.getKey(k.saveString())); }
                else actions.remove(k);
            }
            case "k" -> {
                String name = m.get("k").getAsString();
                if (!name.matches("key\\.(keyboard|mouse)\\.[a-z0-9.]{1,30}")) return;
                if (name.equals(mc.options.keyChat.saveString()) || name.equals(mc.options.keyCommand.saveString())) return;
                if (down && screen != null) {
                    if (usable(screen) && name.equals(mc.options.keyInventory.saveString())) screen.onClose();
                    return;
                }
                InputConstants.Key key = InputConstants.getKey(name);
                KeyMapping.set(key, down);
                if (down) { held.add(key); KeyMapping.click(key); } else held.remove(key);
            }
            case "look" -> {
                if (screen == null) mc.player.turn(clamp(m.get("x").getAsDouble(), 400), clamp(m.get("y").getAsDouble(), 400));
            }
            case "scroll" -> {
                if (screen != null) {
                    if (usable(screen)) screen.mouseScrolled(lastX, lastY, 0, m.get("v").getAsInt() > 0 ? -1 : 1);
                } else if (mc.player != null) {
                    var inv = mc.player.getInventory();
                    inv.setSelectedSlot(Math.floorMod(inv.getSelectedSlot() + (m.get("v").getAsInt() > 0 ? 1 : -1), 9));
                }
            }
            case "mouse" -> {
                if (!usable(screen)) {
                    button = -1;
                    return;
                }
                var window = mc.getWindow();
                double fx = Math.max(0, Math.min(1, m.get("x").getAsDouble()));
                double fy = Math.max(0, Math.min(1, m.get("y").getAsDouble()));
                double x = fx * window.getGuiScaledWidth(), y = fy * window.getGuiScaledHeight();
                MouseAccessor mouse = (MouseAccessor) mc.mouseHandler;
                mouse.minelink$setX(fx * window.getScreenWidth());
                mouse.minelink$setY(fy * window.getScreenHeight());
                String phase = m.get("p").getAsString();
                if (phase.equals("down")) {
                    int requested = m.has("b") ? m.get("b").getAsInt() : 0;
                    int next = requested == 1 ? InputConstants.MOUSE_BUTTON_MIDDLE
                        : requested == 2 ? InputConstants.MOUSE_BUTTON_RIGHT : InputConstants.MOUSE_BUTTON_LEFT;
                    if (button >= 0) {
                        screen.mouseReleased(new MouseButtonEvent(lastX, lastY, new MouseButtonInfo(button, mods)));
                    }
                    button = next;
                    screen.mouseMoved(x, y);
                    screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(button, mods)), false);
                } else if (phase.equals("up")) {
                    int requested = m.has("b") ? m.get("b").getAsInt() : -1;
                    int released = requested == 1 ? InputConstants.MOUSE_BUTTON_MIDDLE
                        : requested == 2 ? InputConstants.MOUSE_BUTTON_RIGHT
                        : requested == 0 ? InputConstants.MOUSE_BUTTON_LEFT : button;
                    screen.mouseMoved(x, y);
                    if (button >= 0 && released == button)
                        screen.mouseReleased(new MouseButtonEvent(x, y, new MouseButtonInfo(button, mods)));
                    button = -1;
                } else if (phase.equals("move")) {
                    screen.mouseMoved(x, y);
                    if (button >= 0)
                        screen.mouseDragged(new MouseButtonEvent(x, y, new MouseButtonInfo(button, mods)), x - lastX, y - lastY);
                } else if (phase.equals("hover")) {
                    screen.mouseMoved(x, y);
                }
                lastX = x;
                lastY = y;
            }
            default -> {}
        }
    }

    private static double clamp(double v, double max) { return Math.max(-max, Math.min(max, v)); }

    /** Lets go of everything the viewer was holding. */
    static void release() {
        Minecraft.getInstance().execute(() -> {
            for (InputConstants.Key k : held) KeyMapping.set(k, false);
            for (KeyMapping k : actions) k.setDown(false);
            held.clear();
            actions.clear();
            Minecraft mc = Minecraft.getInstance();
            Screen screen = mc.gui.screen();
            if (button >= 0 && usable(screen)) {
                screen.mouseReleased(new MouseButtonEvent(lastX, lastY, new MouseButtonInfo(button, 0)));
            }
            button = -1;
        });
    }
}
