package minelink;

import com.google.gson.*;
import dev.onvoid.webrtc.*;
import dev.onvoid.webrtc.media.video.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import com.mojang.blaze3d.platform.NativeImage;

/** One hosting session: the code, the pending request and at most one approved viewer. */
final class Session {
    record Request(String uid, String name, String offer) {}

    final String code;
    volatile Request pending;
    volatile String viewer;          // name of the approved viewer
    volatile String status = "Starting...";
    volatile boolean ready, stopped;
    private final Firebase fb = new Firebase();
    private final ScheduledExecutorService net = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService video = Executors.newSingleThreadExecutor();
    private final Set<String> handled = ConcurrentHashMap.newKeySet();
    private PeerConnectionFactory factory;
    private volatile RTCPeerConnection pc;
    private volatile RTCDataChannel channel;
    private volatile CustomVideoSource source;
    private volatile String viewerUid;
    private volatile boolean encoding;
    volatile int maxWidth = 960, fps = 30;
    private long lastFrame;

    Session() {
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 10; i++) b.append(r.nextInt(10));
        code = b.toString();
        net.execute(() -> {
            try {
                factory = new PeerConnectionFactory();
                JsonObject room = new JsonObject();
                room.addProperty("owner", fb.signIn());
                fb.put("rooms/" + code, room);
                ready = true;
                status = "Waiting for someone to join";
                net.scheduleWithFixedDelay(this::poll, 1, 2, TimeUnit.SECONDS);
            } catch (Throwable e) {
                status = "Could not host (see game log)";
                MineLink.LOG.error("Host failed", e);
            }
        });
    }

    private void poll() {
        if (stopped || viewer != null || pending != null) return;
        try {
            JsonElement peers = fb.get("rooms/" + code + "/peers");
            if (!peers.isJsonObject()) return;
            for (var e : peers.getAsJsonObject().entrySet()) {
                JsonObject p = e.getValue().getAsJsonObject();
                if (handled.contains(e.getKey()) || !p.has("offer") || p.has("answer")) continue;
                String name = p.has("name") ? p.get("name").getAsString().replaceAll("[^A-Za-z0-9 _-]", "") : "Someone";
                pending = new Request(e.getKey(), name.isBlank() ? "Someone" : name, p.get("offer").getAsString());
                status = pending.name() + " wants to join";
                MineLink.say(pending.name() + " wants to join. Type /minelink to approve or deny.");
                return;
            }
        } catch (Exception e) {
            MineLink.LOG.warn("Poll failed: {}", e.getMessage());
        }
    }

    void deny() {
        Request q = pending;
        if (q == null) return;
        handled.add(q.uid());
        pending = null;
        status = "Waiting for someone to join";
        net.execute(() -> quietly(() -> fb.put("rooms/" + code + "/peers/" + q.uid() + "/answer", new JsonPrimitive("denied"))));
    }

    void approve() {
        Request q = pending;
        if (q == null) return;
        handled.add(q.uid());
        pending = null;
        viewer = q.name();
        viewerUid = q.uid();
        status = "Connecting " + q.name() + "...";
        net.execute(() -> {
            try { connect(q); } catch (Throwable e) {
                MineLink.LOG.error("Connect failed", e);
                kick();
            }
        });
    }

    private void connect(Request q) throws Exception {
        RTCConfiguration config = new RTCConfiguration();
        RTCIceServer stun = new RTCIceServer();
        stun.urls.add("stun:stun.l.google.com:19302");
        config.iceServers.add(stun);
        CompletableFuture<Void> gathered = new CompletableFuture<>();
        RTCPeerConnection peer = factory.createPeerConnection(config, new PeerConnectionObserver() {
            @Override public void onIceCandidate(RTCIceCandidate c) {}
            @Override public void onIceGatheringChange(RTCIceGatheringState s) {
                if (s == RTCIceGatheringState.COMPLETE) gathered.complete(null);
            }
            @Override public void onDataChannel(RTCDataChannel dc) { listen(dc, q.uid()); }
            @Override public void onConnectionChange(RTCPeerConnectionState s) {
                if (!q.uid().equals(viewerUid)) return;
                if (s == RTCPeerConnectionState.CONNECTED) status = q.name() + " is playing";
                if (s == RTCPeerConnectionState.FAILED || s == RTCPeerConnectionState.CLOSED) net.execute(Session.this::kick);
            }
        });
        pc = peer;
        CompletableFuture<Void> remote = new CompletableFuture<>();
        peer.setRemoteDescription(new RTCSessionDescription(RTCSdpType.OFFER, q.offer()), done(remote));
        remote.get(10, TimeUnit.SECONDS);
        source = new CustomVideoSource();
        peer.addTrack(factory.createVideoTrack("minecraft", source), List.of("minecraft"));
        CompletableFuture<RTCSessionDescription> answer = new CompletableFuture<>();
        peer.createAnswer(new RTCAnswerOptions(), new CreateSessionDescriptionObserver() {
            @Override public void onSuccess(RTCSessionDescription d) { answer.complete(d); }
            @Override public void onFailure(String e) { answer.completeExceptionally(new IllegalStateException(e)); }
        });
        CompletableFuture<Void> local = new CompletableFuture<>();
        peer.setLocalDescription(answer.get(10, TimeUnit.SECONDS), done(local));
        local.get(10, TimeUnit.SECONDS);
        try { gathered.get(4, TimeUnit.SECONDS); } catch (TimeoutException ignored) {}
        fb.put("rooms/" + code + "/peers/" + q.uid() + "/answer", new JsonPrimitive(peer.getLocalDescription().sdp));
    }

    private static SetSessionDescriptionObserver done(CompletableFuture<Void> f) {
        return new SetSessionDescriptionObserver() {
            @Override public void onSuccess() { f.complete(null); }
            @Override public void onFailure(String e) { f.completeExceptionally(new IllegalStateException(e)); }
        };
    }

    private void listen(RTCDataChannel dc, String uid) {
        channel = dc;
        dc.registerObserver(new RTCDataChannelObserver() {
            @Override public void onBufferedAmountChange(long previous) {}
            @Override public void onStateChange() {
                if (dc.getState() == RTCDataChannelState.CLOSED && uid.equals(viewerUid)) net.execute(Session.this::kick);
            }
            @Override public void onMessage(RTCDataChannelBuffer buffer) {
                if (!uid.equals(viewerUid) || buffer.data.remaining() > 500) return;
                String text = StandardCharsets.UTF_8.decode(buffer.data).toString();
                Remote.receive(uid, text);
            }
        });
    }

    boolean isViewer(String uid) { return uid.equals(viewerUid); }

    boolean wantsFrame() {
        if (viewer == null || source == null || encoding) return false;
        long now = System.nanoTime();
        if (now - lastFrame < 1_000_000_000L / fps - 2_000_000) return false;
        lastFrame = now;
        return true;
    }

    void send(String text) {
        RTCDataChannel dc = channel;
        if (dc == null || dc.getState() != RTCDataChannelState.OPEN) return;
        quietly(() -> dc.send(new RTCDataChannelBuffer(java.nio.ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)), false)));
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

    void kick() {
        String uid = viewerUid;
        if (uid == null) return;
        viewerUid = null;
        viewer = null;
        source = null;
        status = "Waiting for someone to join";
        Remote.release();
        RTCPeerConnection old = pc;
        pc = null;
        channel = null;
        net.execute(() -> {
            if (old != null) quietly(old::close);
            quietly(() -> fb.delete("rooms/" + code + "/peers/" + uid));
        });
        MineLink.say("Viewer disconnected.");
    }

    void stop() {
        kick();
        stopped = true;
        net.execute(() -> quietly(() -> fb.delete("rooms/" + code)));
        net.shutdown();
        video.shutdown();
    }

    private interface Action { void run() throws Exception; }

    private static void quietly(Action a) {
        try { a.run(); } catch (Exception e) { MineLink.LOG.warn("{}", e.getMessage()); }
    }
}
