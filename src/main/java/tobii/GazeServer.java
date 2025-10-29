package tobii;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

import java.net.InetSocketAddress;
import java.util.concurrent.CopyOnWriteArrayList;

public class GazeServer extends WebSocketServer {

    private final CopyOnWriteArrayList<WebSocket> clients = new CopyOnWriteArrayList<>();
    private final GazeCollector collector;

    public GazeServer(int port, GazeCollector collector) {
        super(new InetSocketAddress(port));
        this.collector = collector;

        // Pump Tobii -> WS clients
        collector.setListener(new GazeCollector.Listener() {
            @Override
            public void onGaze(double x, double y, boolean valid, long t) {
                // {"type":"gaze","x":0.123456,"y":0.654321,"valid":true,"t":1730123456789}
                String json = String.format("{\"type\":\"gaze\",\"x\":%.7f,\"y\":%.7f,\"valid\":%s,\"t\":%d}",
                        x, y, valid, t);
                broadcastSafe(json);
            }

            @Override
            public void onFixation(double fx, double fy, long durMs, long tEnd) {
                // {"type":"fixation","x":0.5,"y":0.5,"dur":2100,"t":1730123456789}
                String json = String.format("{\"type\":\"fixation\",\"x\":%.7f,\"y\":%.7f,\"dur\":%d,\"t\":%d}",
                        fx, fy, durMs, tEnd);
                broadcastSafe(json);
            }
        });
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        clients.add(conn);
        System.out.println("Client connected: " + conn.getRemoteSocketAddress());
        sendSafe(conn, "{\"status\":\"connected\"}");
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        clients.remove(conn);
        System.out.println("Client disconnected: " + conn.getRemoteSocketAddress() + " reason=" + reason);
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        try {
            // Very small "parser" good enough for {"cmd":"start", "...":"..."} shapes
            String cmd = extract(message, "cmd");
            if (cmd == null) {
                sendError(conn, "missing cmd");
                return;
            }

            if ("start".equalsIgnoreCase(cmd)) {
                String pid   = extract(message, "participantId");
                String act   = extract(message, "activity");
                String set   = extract(message, "setId");
                String sid   = extract(message, "sessionId");
                String title = extract(message, "title"); // optional

                if (pid == null || act == null) {
                    sendError(conn, "participantId and activity are required");
                    return;
                }
                // set/session/title are optional but recommended
                if (set == null) set = "unknown";
                if (sid == null) sid = "nosession";
                if (title == null) title = "";

                System.out.println(String.format("▶️  START pid=%s set=%s act=%s session=%s title=\"%s\"",
                        pid, set, act, sid, title));

                // Start the collector with the richer signature
                try {
                    collector.start(pid, set, act, sid, title);
                    sendSafe(conn, "{\"status\":\"started\"}");
                } catch (Exception e) {
                    e.printStackTrace();
                    sendError(conn, "collector.start failed: " + e.getMessage());
                }

            } else if ("stop".equalsIgnoreCase(cmd)) {
                System.out.println("⏹️  STOP requested");
                collector.stop();
                sendSafe(conn, "{\"status\":\"stopped\"}");

            } else {
                sendError(conn, "unknown cmd: " + cmd);
            }

        } catch (Exception e) {
            e.printStackTrace();
            sendError(conn, "exception: " + e.getMessage());
        }
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        System.err.println("WebSocket error: " + ex.getMessage());
        ex.printStackTrace();
        if (conn != null) {
            sendError(conn, "server error: " + ex.getMessage());
        }
    }

    @Override
    public void onStart() {
        System.out.println("🚀 GazeServer started on port " + getPort());
    }

    /* -------------------- helpers -------------------- */

    private void broadcastSafe(String json) {
        for (WebSocket c : clients) {
            try {
                if (c != null && c.isOpen()) {
                    c.send(json);
                }
            } catch (Exception ignored) {}
        }
    }

    private void sendSafe(WebSocket c, String json) {
        try {
            if (c != null && c.isOpen()) c.send(json);
        } catch (Exception ignored) {}
    }

    private void sendError(WebSocket c, String msg) {
        sendSafe(c, "{\"status\":\"error\",\"message\":\"" + escapeJson(msg) + "\"}");
    }

    /**
     * Extracts a simple JSON string field value: "key":"value".
     * Not a full JSON parser; suited to our small control messages.
     */
    private String extract(String json, String key) {
        if (json == null || key == null) return null;
        String needle = "\"" + key + "\":";
        int i = json.indexOf(needle);
        if (i < 0) return null;

        // Find first quote after the colon
        int s = json.indexOf('"', i + needle.length());
        if (s < 0) return null;
        s++; // move past the opening quote

        int e = json.indexOf('"', s);
        if (e < 0) return null;

        return json.substring(s, e);
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        // very small escaper for quotes and backslashes
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
