package tobii;

import java.awt.Dimension;
import java.awt.Toolkit;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;                // ✅ use Paths.get(...)
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class GazeCollector {

    // Tunables
    private static final float FIXATION_RADIUS = 0.05f;        // in normalized (0..1) units
    private static final long  MIN_FIXATION_DURATION = 2000L;  // ms

    public interface Listener {
        void onGaze(double x, double y, boolean valid, long t);
        void onFixation(double fx, double fy, long durMs, long tEnd);
    }

    private Listener listener;

    // Scheduler
    private final ScheduledExecutorService exec =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "gaze-poller");
                t.setDaemon(true);
                return t;
            });
    private ScheduledFuture<?> pollTask;

    // State
    private final AtomicBoolean collecting = new AtomicBoolean(false);
    private Writer gazeCsv;
    private Writer fixCsv;

    // Session meta
    private String participantId = "anon";
    private String setId = "unknown";
    private String activity = "unknown";
    private String sessionId = "nosession";
    private String title = "";

    // Screen geometry
    private int screenWidth;
    private int screenHeight;

    // Fixation detection
    private float[] lastGaze = null;
    private long fixationStartTime = 0L;
    private float fixationStartX = 0f;
    private float fixationStartY = 0f;
    private boolean inFixation = false;

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter
            .ofPattern("yyyyMMdd_HHmmss")
            .withZone(ZoneId.systemDefault());

    public GazeCollector() {
        Dimension sz = Toolkit.getDefaultToolkit().getScreenSize();
        this.screenWidth = (int) sz.getWidth();
        this.screenHeight = (int) sz.getHeight();
        System.out.println("Screen Width=" + screenWidth + " Height=" + screenHeight);
    }

    public void setListener(Listener l) { this.listener = l; }

    /**
     * Start a new collection session.
     */
    public synchronized void start(String participantId, String setId, String activity, String sessionId, String title) throws IOException {
        if (collecting.get()) {
            System.out.println("GazeCollector.start() already collecting; ignoring.");
            return;
        }

        this.participantId = (participantId != null) ? participantId : "anon";
        this.setId         = (setId != null) ? setId : "unknown";
        this.activity      = (activity != null) ? activity : "unknown";
        this.sessionId     = (sessionId != null) ? sessionId : "nosession";
        this.title         = (title != null) ? title : "";

        // Optional: store in a data/ directory
        Files.createDirectories(Paths.get("data"));           // ✅ Paths.get

        String ts = TS_FMT.format(Instant.now());
        String gazeName = String.format("data/gaze_%s_%s_%s_%s_%s.csv", ts, this.participantId, this.setId, this.activity, this.sessionId);
        String fixName  = String.format("data/fixations_%s_%s_%s_%s_%s.csv", ts, this.participantId, this.setId, this.activity, this.sessionId);

        try {
            gazeCsv = openUtf8Writer(gazeName);
            fixCsv  = openUtf8Writer(fixName);

            // Headers
            gazeCsv.write("timestamp_ms,xRatio,yRatio,xPos,yPos,valid,participantId,sessionId,setId,activity,title\n");
            fixCsv.write("start_ts_ms,end_ts_ms,duration_ms,fxRatio,fyRatio,fxPos,fyPos,participantId,sessionId,setId,activity,title\n");
            gazeCsv.flush();
            fixCsv.flush();

            System.out.printf("CSV files created: %s, %s%n", gazeName, fixName);
        } catch (IOException e) {
            closeQuietly(gazeCsv);
            closeQuietly(fixCsv);
            gazeCsv = null;
            fixCsv = null;
            throw e;
        }

        // Reset fixation state
        lastGaze = null;
        fixationStartTime = 0L;
        fixationStartX = 0f;
        fixationStartY = 0f;
        inFixation = false;

        // Start polling ~60Hz
        collecting.set(true);
        pollTask = exec.scheduleAtFixedRate(() -> {
            try { tick(); } catch (Throwable t) { t.printStackTrace(); }
        }, 0, 16, TimeUnit.MILLISECONDS);
    }

    /**
     * Stop current collection and close files.
     */
    public synchronized void stop() {
        if (!collecting.getAndSet(false)) {
            System.out.println("GazeCollector.stop() not collecting; ignoring.");
            return;
        }
        if (pollTask != null) {
            pollTask.cancel(true);
            pollTask = null;
        }

        closeQuietly(gazeCsv);
        closeQuietly(fixCsv);
        gazeCsv = null;
        fixCsv = null;

        lastGaze = null;
        fixationStartTime = 0L;
        inFixation = false;

        System.out.println("Stopped gaze collection and closed CSVs");
    }

    private void tick() {
        if (!collecting.get()) return;

        float[] pos = Tobii.gazePosition();
        if (pos == null || pos.length < 2) {
            return;
        }

        double xRatio = pos[0];
        double yRatio = pos[1];
        long timestamp = (pos.length > 2) ? (long) pos[2] : System.currentTimeMillis();
        boolean valid = xRatio >= 0 && yRatio >= 0 && xRatio <= 1 && yRatio <= 1;

        int xPos = (int) Math.round(xRatio * screenWidth);
        int yPos = (int) Math.round(yRatio * screenHeight);

        // --- Write gaze row
        if (gazeCsv != null) {
            try {
                gazeCsv.write(String.format(Locale.US,
                        "%d,%.7f,%.7f,%d,%d,%s,%s,%s,%s,%s,%s%n",
                        timestamp, xRatio, yRatio, xPos, yPos, valid,
                        participantId, sessionId, setId, activity, csvQuote(title)));
                gazeCsv.flush(); // simple; can batch if needed
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        if (listener != null) {
            listener.onGaze(xRatio, yRatio, valid, timestamp);
        }

        // --- Fixation detection
        boolean continuing = (lastGaze != null) && isWithinRadius(pos, lastGaze, FIXATION_RADIUS);

        if (!inFixation) {
            if (continuing) {
                inFixation = true;
                fixationStartTime = (pos.length > 2) ? (long) pos[2] : System.currentTimeMillis();
                fixationStartX = lastGaze[0];
                fixationStartY = lastGaze[1];
            }
        } else {
            long dur = timestamp - fixationStartTime;
            if (!continuing) {
                inFixation = false;
            } else if (dur >= MIN_FIXATION_DURATION) {
                writeFixation(fixationStartTime, timestamp, dur, fixationStartX, fixationStartY);
                inFixation = false; // require a break before the next fixation
            }
        }

        lastGaze = pos.clone();
    }

    private void writeFixation(long startTs, long endTs, long durationMs, float fxRatio, float fyRatio) {
        int fxPos = (int) Math.round(fxRatio * screenWidth);
        int fyPos = (int) Math.round(fyRatio * screenHeight);
        if (fixCsv != null) {
            try {
                fixCsv.write(String.format(Locale.US,
                        "%d,%d,%d,%.7f,%.7f,%d,%d,%s,%s,%s,%s,%s%n",
                        startTs, endTs, durationMs, fxRatio, fyRatio, fxPos, fyPos,
                        participantId, sessionId, setId, activity, csvQuote(title)));
                fixCsv.flush();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        if (listener != null) {
            listener.onFixation(fxRatio, fyRatio, durationMs, endTs);
        }
    }

    private static boolean isWithinRadius(float[] a, float[] b, float radius) {
        float dx = a[0] - b[0];
        float dy = a[1] - b[1];
        return (dx * dx + dy * dy) <= (radius * radius);
    }

    private static Writer openUtf8Writer(String filename) throws IOException {
        Path p = Paths.get(filename);      // ✅ Paths.get
        return Files.newBufferedWriter(
                p,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
        );
    }

    private static void closeQuietly(Writer w) {
        if (w == null) return;
        try { w.close(); } catch (Exception ignored) {}
    }

    // Minimal CSV quoting for free-text fields
    private static String csvQuote(String s) {
        if (s == null || s.isEmpty()) return "";
        boolean need = s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r");
        if (!need) return s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
