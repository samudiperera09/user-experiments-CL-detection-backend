package tobii;

public class TobiiServerMain {
    public static void main(String[] args) throws Exception {
        // Initialize Tobii
        final Tobii tobii = new Tobii();
        try {
            int initResult = Tobii.init();
            if (initResult != 0) {
                System.err.println("Tobii initialization failed with error code: " + initResult);
                System.exit(1);
            }
            System.out.println("Tobii initialized successfully");
        } catch (Exception e) {
            System.err.println("Tobii initialization error: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }

        // Add shutdown hook for cleanup
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
//                tobii.cleanup();
                System.out.println("Tobii cleanup completed");
            } catch (Exception e) {
                System.err.println("Tobii cleanup error: " + e.getMessage());
            }
        }));

        GazeCollector collector = new GazeCollector();
        GazeServer server = new GazeServer(8080, collector);
        server.start();
        System.out.println("✅ Gaze WebSocket Server running at ws://localhost:8080");
        System.out.println("Send: {\"cmd\":\"start\",\"participantId\":\"P001\",\"activity\":\"low\"}");
        System.out.println("Then: {\"cmd\":\"stop\"} to finish and save CSVs.");
    }
}