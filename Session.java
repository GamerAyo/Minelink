package minelink;

import com.google.gson.*;
import dev.onvoid.webrtc.*;
import dev.onvoid.webrtc.media.video.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import net.fabricmc.loader.api.FabricLoader;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import com.mojang.blaze3d.platform.NativeImage;

/** One hosting session: the code, the pending request and the approved viewers. */
final class Session {
    static final int MAX_VIEWERS = 4;
    record Request(String uid, String name, String offer) {}

    static final class Peer {
        final String uid, name;
        volatile RTCPeerConnection pc;
        volatile RTCDataChannel channel;
        Peer(String uid, String name) { this.uid = uid; this.name = name; }
    }

    volatile String code = savedCode();
    final Map<String, Peer> peers = new ConcurrentHashMap<>();
    volatile Request pending;
    volatile String status = "Starting...";
    volatile boolean ready, stopped;
    private final Firebase fb = new Firebase();
    private final ScheduledExecutorService net = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService video = Executors.newSingleThreadExecutor();
    private final Set<String> handled = ConcurrentHashMap.newKeySet(); // offers already answered
    private PeerConnectionFactory factory;
    private VideoTrack track;
    private volatile CustomVideoSource source;
    private volatile boolean encoding;
    volatile int maxWidth = 960, fps = 30;
    private long lastFrame;

    Session() {
        net.execute(() -> {
            try {
                factory = new PeerConnectionFactory();
                source = new CustomVideoSource();
                track = factory.createVideoTrack("minecraft", source);
                JsonObject room = new JsonObject();
                room.addProperty("owner", fb.signIn());
                try {
                    fb.put("rooms/" + code, room);
                } catch (Exception taken) { // the saved code is still held by an old session
                    code = newCode();
                    fb.put("rooms/" + code, room);
                }
                saveCode(code);
                ready = true;
                status = "Waiting for people to join";
                net.scheduleWithFixedDelay(this::poll, 1, 2, TimeUnit.SECONDS);
            } catch (Throwable e) {
                status = "Could not host (see game log)";
                MineLink.LOG.error("Host failed", e);
            }
        });
    }

    private static Path codeFile() { return FabricLoader.getInstance().getConfigDir().resolve("minelink-code.txt"); }

    private static String newCode() {
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 10; i++) b.append(r.nextInt(10));
        return b.toString();
    }

    private static String savedCode() {
        try {
            String c = Files.readString(codeFile()).trim();
            if (c.matches("[0-9]{10}")) return c;
        } catch (Exception ignored) {}
        return newCode();
    }

    private static void saveCode(String c) {
        try { Files.writeString(codeFile(), c); } catch (Exception e) { MineLink.LOG.warn("Could not save code", e); }
    }

    static void forgetCode() { quietly(() -> Files.deleteIfExists(codeFile())); }

    private void poll() {
        if (stopped || pending != null) return;
        try {
            JsonElement all = fb.get("rooms/" + code + "/peers");
            if (!all.isJsonObject()) return;
            for (var e : all.getAsJsonObject().entrySet()) {
                JsonObject p = e.getValue().getAsJsonObject();
                if (!p.has("offer") || p.has("answer")) continue;
                String offer = p.get("offer").getAsString();
                if (handled.contains(offer)) continue;
                String name = p.has("name") ? p.get("name").getAsString().replaceAll("[^A-Za-z0-9 _-]", "") : "Someone";
                pending = new Request(e.getKey(), name.isBlank() ? "Someone" : name, offer);
                status = pending.name() + " wants to join";
                MineLink.say(pending.name() + " wants to join. Type /minelink to approve or deny.");
                return;
            }
        } catch (Exception e) {
            MineLink.LOG.warn("Poll failed: {}", e.getMessage());
        }
    }

    private void idle() {
        status = peers.isEmpty() ? "Waiting for people to join" : peers.size() + " connected";
    }

    void deny() {
        Request q = pending;
        if (q == null) return;
        handled.add(q.offer());
        pending = null;
        idle();
        net.execute(() -> quietly(() -> fb.put("rooms/" + code + "/peers/" + q.uid() + "/answer", new JsonPrimitive("denied"))));
    }

    void approve() {
        Request q = pending;
        if (q == null) return;
        if (!peers.containsKey(q.uid()) && peers.size() >= MAX_VIEWERS) { deny(); return; }
        handled.add(q.offer());
        pending = null;
        Peer old = peers.remove(q.uid()); // same phone coming back
        if (old != null) close(old);
        Peer peer = new Peer(q.uid(), q.name());
        peers.put(q.uid(), peer);
        idle();
        net.execute(() -> {
            try { connect(q, peer); } catch (Throwable e) {
                MineLink.LOG.error("Connect failed", e);
                drop(peer);
            }
        });
    }

    private void connect(Request q, Peer viewer) throws Exception {
        RTCConfiguration config = new RTCConfiguration();
        RTCIceServer stun = new RTCIceServer();
        stun.urls.add("stun:stun.l.google.com:19302");
        config.iceServers.add(stun);
        CompletableFuture<Void> gathered = new CompletableFuture<>();
        RTCPeerConnection pc = factory.createPeerConnection(config, new PeerConnectionObserver() {
            @Override public void onIceCandidate(RTCIceCandidate c) {}
            @Override public void onIceGatheringChange(RTCIceGatheringState s) {
                if (s == RTCIceGatheringState.COMPLETE) gathered.complete(null);
            }
            @Override public void onDataChannel(RTCDataChannel dc) { listen(dc, viewer); }
            @Override public void onConnectionChange(RTCPeerConnectionState s) {
                if (s == RTCPeerConnectionState.FAILED || s == RTCPeerConnectionState.CLOSED) drop(viewer);
            }
        });
        viewer.pc = pc;
        CompletableFuture<Void> remote = new CompletableFuture<>();
        pc.setRemoteDescription(new RTCSessionDescription(RTCSdpType.OFFER, q.offer()), done(remote));
        remote.get(10, TimeUnit.SECONDS);
        pc.addTrack(track, List.of("minecraft"));
        CompletableFuture<RTCSessionDescription> answer = new CompletableFuture<>();
        pc.createAnswer(new RTCAnswerOptions(), new CreateSessionDescriptionObserver() {
            @Override public void onSuccess(RTCSessionDescription d) { answer.complete(d); }
            @Override public void onFailure(String e) { answer.completeExceptionally(new IllegalStateException(e)); }
        });
        CompletableFuture<Void> local = new CompletableFuture<>();
        pc.setLocalDescription(answer.get(10, TimeUnit.SECONDS), done(local));
        local.get(10, TimeUnit.SECONDS);
        try { gathered.get(4, TimeUnit.SECONDS); } catch (TimeoutException ignored) {}
        fb.put("rooms/" + code + "/peers/" + q.uid() + "/answer", new JsonPrimitive(pc.getLocalDescription().sdp));
    }

    private static SetSessionDescriptionObserver done(CompletableFuture<Void> f) {
        return new SetSessionDescriptionObserver() {
            @Override public void onSuccess() { f.complete(null); }
            @Override public void onFailure(String e) { f.completeExceptionally(new IllegalStateException(e)); }
        };
    }

    private void listen(RTCDataChannel dc, Peer viewer) {
        viewer.channel = dc;
        dc.registerObserver(new RTCDataChannelObserver() {
            @Override public void onBufferedAmountChange(long previous) {}
            @Override public void onStateChange() {
                if (dc.getState() == RTCDataChannelState.CLOSED) drop(viewer);
            }
            @Override public void onMessage(RTCDataChannelBuffer buffer) {
                if (peers.get(viewer.uid) != viewer || buffer.data.remaining() > 500) return;
                String text = StandardCharsets.UTF_8.decode(buffer.data).toString();
                Remote.receive(viewer.uid, text);
            }
        });
    }

    boolean isViewer(String uid) { return peers.containsKey(uid); }

    boolean wantsFrame() {
        if (peers.isEmpty() || source == null || encoding) return false;
        long now = System.nanoTime();
        if (now - lastFrame < 1_000_000_000L / fps - 2_000_000) return false;
        lastFrame = now;
        return true;
    }

    void send(String text) {
        for (Peer p : peers.values()) {
            RTCDataChannel dc = p.channel;
            if (dc == null || dc.getState() != RTCDataChannelState.OPEN) continue;
            quietly(() -> dc.send(new RTCDataChannelBuffer(java.nio.ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)), false)));
        }
    }

    /** Takes ownership of the image and closes it. */
    void frame(NativeImage img) {
        if (stopped || encoding || source == null) { img.close(); return; }
        encoding = true;
        video.execute(() -> {
            try (img) {
                CustomVideoSource out = source;
                if (out == null) return;
                int sw = img.getWidth(), sh = img.getHeight();
                int w = Math.min(maxWidth, sw) & ~1;
                int h = (int) ((long) sh * w / sw) & ~1;
                if (w < 2 || h < 2) return;
                NativeI420Buffer buf = NativeI420Buffer.allocate(w, h);
                var y = buf.getDataY(); var u = buf.getDataU(); var v = buf.getDataV();
                java.util.stream.IntStream.range(0, h).parallel().forEach(j -> {
                    int sy = j * sh / h;
                    for (int i = 0; i < w; i++) {
                        int p = img.getPixel(i * sw / w, sy);
                        int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
                        y.put(j * buf.getStrideY() + i, (byte) ((66 * r + 129 * g + 25 * b + 128 >> 8) + 16));
                        if ((i & 1) == 0 && (j & 1) == 0) {
                            u.put((j / 2) * buf.getStrideU() + i / 2, (byte) ((-38 * r - 74 * g + 112 * b + 128 >> 8) + 128));
                            v.put((j / 2) * buf.getStrideV() + i / 2, (byte) ((112 * r - 94 * g - 18 * b + 128 >> 8) + 128));
                        }
                    }
                });
                VideoFrame f = new VideoFrame(buf, System.nanoTime());
                out.pushFrame(f);
                f.release();
            } catch (Throwable e) {
                MineLink.LOG.warn("Frame failed", e);
            } finally {
                encoding = false;
            }
        });
    }

    private void close(Peer p) {
        Remote.release();
        RTCPeerConnection pc = p.pc;
        if (pc != null) net.execute(() -> quietly(pc::close));
    }

    /** The connection ended on its own. The request node is left alone so they can rejoin. */
    private void drop(Peer p) {
        if (stopped || !peers.remove(p.uid, p)) return;
        close(p);
        idle();
        MineLink.say(p.name + " disconnected.");
    }

    void kick(Peer p) {
        if (!peers.remove(p.uid, p)) return;
        close(p);
        idle();
        net.execute(() -> quietly(() -> fb.delete("rooms/" + code + "/peers/" + p.uid)));
        MineLink.say(p.name + " was kicked.");
    }

    void stop() {
        stopped = true;
        for (Peer p : peers.values()) close(p);
        peers.clear();
        net.execute(() -> quietly(() -> fb.delete("rooms/" + code)));
        net.shutdown();
        video.shutdown();
    }

    private interface Action { void run() throws Exception; }

    private static void quietly(Action a) {
        try { a.run(); } catch (Exception e) { MineLink.LOG.warn("{}", e.getMessage()); }
    }
}
