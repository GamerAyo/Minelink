package minelink;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class MineLinkScreen extends Screen {
    private String state = "";
    private BitMatrix qr;

    private final Screen parent;

    MineLinkScreen(Screen parent) {
        super(Component.literal("MineLink"));
        this.parent = parent;
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    private static String site() {
        try (InputStream in = MineLinkScreen.class.getResourceAsStream("/minelink-site.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private String snapshot() {
        Session s = MineLink.session;
        return s == null ? "off" : s.ready + "|" + s.peers.keySet() + "|" + s.pending + "|" + s.status;
    }

    private void button(String label, int x, int y, int w, Runnable run) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            run.run();
            rebuildWidgets();
        }).bounds(x, y, w, 20).build());
    }

    @Override
    protected void init() {
        state = snapshot();
        Session s = MineLink.session;
        int mid = width / 2, y = height - 28;
        if (s == null) {
            qr = null;
            button("Start hosting", mid - 75, height / 2, 150, () -> MineLink.session = new Session());
            button("Close", mid - 75, height / 2 + 24, 150, this::onClose);
            return;
        }
        if (s.pending != null) {
            button("Approve", mid - 102, y - 24, 100, () -> {
                s.approve();
                minecraft.execute(this::onClose); // leave this screen so the viewer can click the menus
            });
            button("Deny", mid + 2, y - 24, 100, s::deny);
        }
        int i = 0, n = s.peers.size();
        for (Session.Peer p : s.peers.values()) {
            int w = Math.min(100, (width - 8) / Math.max(1, n));
            button("Kick " + p.name, mid - n * w / 2 + w * i++, y - 48, w - 2, () -> s.kick(p));
        }
        button("New code", width - 78, 4, 74, () -> {
            s.stop();
            Session.forgetCode();
            MineLink.session = new Session();
        });
        button("Stop hosting", mid - 102, y, 100, () -> {
            s.stop();
            MineLink.session = null;
        });
        button("Close", mid + 2, y, 100, this::onClose);
        if (s.ready) {
            try {
                qr = new QRCodeWriter().encode(site() + "#" + s.code, BarcodeFormat.QR_CODE, 0, 0, Map.of(EncodeHintType.MARGIN, 2));
            } catch (Exception e) {
                MineLink.LOG.warn("QR failed", e);
            }
        }
    }

    @Override
    public void tick() {
        if (!snapshot().equals(state)) rebuildWidgets();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        Session s = MineLink.session;
        g.centeredText(font, "MineLink v10", width / 2, 8, 0xFFFFFFFF);
        if (s == null) return;
        g.centeredText(font, "Code: " + s.code, width / 2, 22, 0xFF55FF55);
        g.centeredText(font, s.status, width / 2, 34, 0xFFFFFFFF);
        if (qr == null) return;
        int n = qr.getWidth();
        int cell = Math.max(1, (height - 128) / n);
        int x0 = (width - n * cell) / 2, y0 = 46;
        g.fill(x0, y0, x0 + n * cell, y0 + n * cell, 0xFFFFFFFF);
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++)
                if (qr.get(i, j)) g.fill(x0 + i * cell, y0 + j * cell, x0 + (i + 1) * cell, y0 + (j + 1) * cell, 0xFF000000);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
