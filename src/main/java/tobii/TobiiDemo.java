package tobii;

import java.awt.*;

public class TobiiDemo {
    // Threshold for considering gaze points as part of the same fixation (in normalized coordinates)
    private static final float FIXATION_RADIUS = 0.05f;
    // Minimum duration for a fixation in milliseconds
    private static final long MIN_FIXATION_DURATION = 2000;

    public static void main(String[] args) throws Exception {
        Toolkit defaultToolkit = Toolkit.getDefaultToolkit();
        Dimension screenSize = defaultToolkit.getScreenSize();
        double screenWidth = screenSize.getWidth();
        double screenHeight = screenSize.getHeight();
        System.out.println("screenWidth = " + screenWidth + ", screenHeight = " + screenHeight);

        // Variables for tracking fixation
        float[] lastGazePosition = null;
        long fixationStartTime = 0;
        long currentFixationDuration = 0;

        while (true) {
            float[] position = Tobii.gazePosition();

            float xRatio = position[0];
            float yRatio = position[1];

            int xPosition = (int) (xRatio * screenWidth);
            int yPosition = (int) (yRatio * screenHeight);

            String message = "xRatio = " + xRatio +
                    ", yRatio = " + yRatio +
                    ", xPosition = " + xPosition +
                    ", yPosition = " + yPosition;
            System.out.println(message);

            // Update fixation duration
            long currentTime = System.currentTimeMillis();
            currentFixationDuration = updateFixationDuration(position, lastGazePosition, currentTime, fixationStartTime);

            // Output fixation duration if it meets the minimum threshold
            if (currentFixationDuration >= MIN_FIXATION_DURATION) {
                System.out.println("Fixation detected at (" + xRatio + ", " + yRatio + ") for " +
                        currentFixationDuration + " ms");
            }

            // Update last gaze position and fixation start time
            if (isFixationContinuing(position, lastGazePosition)) {
                // Fixation continues; keep the same start time
            } else {
                // New fixation point; reset start time
                fixationStartTime = currentTime;
            }
            lastGazePosition = position.clone();

            Thread.sleep(1000);
        }
    }

    // Function to check if the current gaze position is close to the previous one
    private static boolean isFixationContinuing(float[] currentPosition, float[] lastPosition) {
        if (lastPosition == null) {
            return false; // No previous position to compare with
        }
        float xDiff = currentPosition[0] - lastPosition[0];
        float yDiff = currentPosition[1] - lastPosition[1];
        // Calculate Euclidean distance in normalized coordinates
        float distance = (float) Math.sqrt(xDiff * xDiff + yDiff * yDiff);
        return distance <= FIXATION_RADIUS;
    }

    // Function to update and return the current fixation duration
    private static long updateFixationDuration(float[] currentPosition, float[] lastPosition,
                                               long currentTime, long fixationStartTime) {
        if (isFixationContinuing(currentPosition, lastPosition)) {
            // Fixation continues; calculate duration from start time
            return currentTime - fixationStartTime;
        } else {
            // Fixation broken; return 0 as duration
            return 0;
        }
    }
}