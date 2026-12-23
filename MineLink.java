package minelink;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MineLink implements ClientModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("minelink");
    static volatile Session session;
    private static boolean openMenu;
    private static Boolean oldPause;
    private int ticks;
    private static volatile long lastRenderHook;

    /** Called after each rendered frame, so video can run faster than the 20 ticks per second. */
    public static void afterRender() {
        lastRenderHook = System.currentTimeMillis();
        capture(Minecraft.getInstance());
    }

    private static void capture(Minecraft mc) {
        Session s = session;
        if (s != null && s.wantsFrame()) Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), s::frame);
    }

    public static boolean remoteActive() {
        Session s = session;
        return s != null && !s.peers.isEmpty();
    }

    static void say(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[MineLink] " + text));
        });
    }

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) ->
            dispatcher.register(ClientCommands.literal("minelink").executes(c -> {
                openMenu = true;
                return 1;
            })));
        // A MineLink button on the title screen and pause menu, so hosting works without a world.
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof TitleScreen || screen instanceof PauseScreen)
                Screens.getWidgets(screen).add(Button.builder(Component.literal("MineLink"),
                    b -> client.gui.setScreen(new MineLinkScreen(screen))).bounds(4, 4, 70, 20).build());
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
            if (session != null) session.stop();
        });
    }

    private void tick(Minecraft mc) {
        if (openMenu) {
            openMenu = false;
            mc.gui.setScreen(new MineLinkScreen(null));
        }
        Session s = session;
        if (s != null && s.pending != null && mc.gui.screen() instanceof TitleScreen title)
            mc.gui.setScreen(new MineLinkScreen(title));
        if (remoteActive()) {
            // Keep the game running when the host is away from the PC.
            if (oldPause == null) oldPause = mc.options.pauseOnLostFocus;
            mc.options.pauseOnLostFocus = false;
            if (System.currentTimeMillis() - Remote.lastSeen > 2000) Remote.release();
            if (System.currentTimeMillis() - lastRenderHook > 500) capture(mc); // fallback
            if (++ticks % 2 == 0) s.send("{\"v\":10,\"gui\":" + (mc.gui.screen() != null) + "}");
        } else if (oldPause != null) {
            mc.options.pauseOnLostFocus = oldPause;
            oldPause = null;
        }
    }
}
