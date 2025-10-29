package tobii;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;

public class TobiiFixationDemo {
    public static void main(String[] args) throws Exception {
        // Initialize screen size
        Toolkit defaultToolkit = Toolkit.getDefaultToolkit();
        Dimension screenSize = defaultToolkit.getScreenSize();
        double screenWidth = screenSize.getWidth();
        double screenHeight = screenSize.getHeight();
        System.out.println("Screen Width = " + screenWidth + ", Screen Height = " + screenHeight);

        // Fixation detection parameters
        final double VELOCITY_THRESHOLD = 30.0; // pixels per second, tuned for 1536x864
        final long MIN_FIXATION_DURATION = 100; // ms
        List<Fixation> fixations = new ArrayList<>();
        Fixation currentFixation = null;
        float[] lastPosition = null;
        long lastTimestamp = 0;

        // Initialize Tobii
        Tobii tobii = new Tobii();
//        try {
////            int initResult = Tobii.init();
//            if (initResult != 0) {
//                System.err.println("Tobii initialization failed with error code: " + initResult);
//                System.exit(1);
//            }
//            System.out.println("Tobii initialized successfully");
//        } catch (Exception e) {
//            System.err.println("Tobii initialization error: " + e.getMessage());
//            e.printStackTrace();
//            System.exit(1);
//        }

        try {
            while (true) {
                // Get gaze position (xRatio, yRatio, timestamp)
                float[] position = Tobii.gazePosition();
                if (position == null || position.length < 3) {
                    System.out.println("No gaze data available");
                    Thread.sleep(16); // ~60 Hz
                    continue;
                }

                float xRatio = position[0];
                float yRatio = position[1];
                long timestamp = (long) position[2];

                // Convert to screen coordinates
                int xPosition = (int) (xRatio * screenWidth);
                int yPosition = (int) (yRatio * screenHeight);

                // Skip invalid data (e.g., x=0, y=0 indicates no tracking)
                if (xRatio == 0 && yRatio == 0) {
                    if (currentFixation != null) {
                        long duration = currentFixation.endTime - currentFixation.startTime;
                        if (duration >= MIN_FIXATION_DURATION) {
                            fixations.add(currentFixation);
                            System.out.printf("Fixation %d: x=%.0f, y=%.0f, duration=%d ms%n",
                                    fixations.size(), currentFixation.x, currentFixation.y, duration);
                        }
                        currentFixation = null;
                    }
                    lastPosition = null;
                    Thread.sleep(16);
                    continue;
                }

                // Calculate velocity if we have previous data
                if (lastPosition != null && lastTimestamp != 0) {
                    double dx = (xRatio - lastPosition[0]) * screenWidth;
                    double dy = (yRatio - lastPosition[1]) * screenHeight;
                    double dt = (timestamp - lastTimestamp) / 1000.0; // seconds
                    double velocity = dt > 0 ? Math.sqrt(dx * dx + dy * dy) / dt : 0;

                    if (velocity < VELOCITY_THRESHOLD) {
                        // Part of a fixation
                        if (currentFixation == null) {
                            currentFixation = new Fixation(timestamp, xPosition, yPosition);
                        } else {
                            currentFixation.addPoint(xPosition, yPosition, timestamp);
                        }
                    } else {
                        // End of fixation
                        if (currentFixation != null) {
                            long duration = currentFixation.endTime - currentFixation.startTime;
                            if (duration >= MIN_FIXATION_DURATION) {
                                fixations.add(currentFixation);
                                System.out.printf("Fixation %d: x=%.0f, y=%.0f, duration=%d ms%n",
                                        fixations.size(), currentFixation.x, currentFixation.y, duration);
                            }
                            currentFixation = null;
                        }
                    }
                }

                lastPosition = position;
                lastTimestamp = timestamp;

                // Print gaze position (for reference)
                String message = String.format("Gaze: xRatio=%.3f, yRatio=%.3f, xPosition=%d, yPosition=%d",
                        xRatio, yRatio, xPosition, yPosition);
                System.out.println(message);

                // Calculate and print fixation variability every 10 fixations
                if (fixations.size() > 0 && fixations.size() % 10 == 0) {
                    double[] durations = fixations.stream().mapToDouble(f -> f.endTime - f.startTime).toArray();
                    double meanDuration = durations.length > 0 ?
                            durations[durations.length - 1] : 0;
                    double variability = calculateStandardDeviation(durations);
                    System.out.printf("Fixation Variability (std dev): %.2f ms, Total Fixations: %d, Last fixation duration: %.0f ms%n",
                            variability, fixations.size(), meanDuration);
                }

                Thread.sleep(16); // ~60 Hz
            }
        } catch (Exception e) {
            System.err.println("Error during gaze collection: " + e.getMessage());
            e.printStackTrace();
        } finally {
            try {
//                tobii.cleanup();
                System.out.println("Tobii cleanup completed");
            } catch (Exception e) {
                System.err.println("Tobii cleanup error: " + e.getMessage());
            }
        }
    }

    // Helper class to store fixation data
    static class Fixation {
        long startTime;
        long endTime;
        double x;
        double y;
        List<double[]> points;

        Fixation(long startTime, double x, double y) {
            this.startTime = startTime;
            this.endTime = startTime;
            this.x = x;
            this.y = y;
            this.points = new ArrayList<>();
            this.points.add(new double[]{x, y});
        }

        void addPoint(double x, double y, long timestamp) {
            points.add(new double[]{x, y});
            this.endTime = timestamp;
            // Update mean position
            this.x = points.stream().mapToDouble(p -> p[0]).average().orElse(x);
            this.y = points.stream().mapToDouble(p -> p[1]).average().orElse(y);
        }
    }

    // Calculate standard deviation of fixation durations
    static double calculateStandardDeviation(double[] durations) {
        if (durations.length == 0) return 0;
        double mean = 0;
        for (double d : durations) mean += d;
        mean /= durations.length;
        double sumSquaredDiff = 0;
        for (double d : durations) {
            sumSquaredDiff += (d - mean) * (d - mean);
        }
        return durations.length > 1 ? Math.sqrt(sumSquaredDiff / (durations.length - 1)) : 0;
    }
}