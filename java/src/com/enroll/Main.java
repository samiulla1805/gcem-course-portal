package com.enroll;

import com.enroll.server.WebServer;
import com.enroll.service.CEngineBridge;
import com.enroll.service.EnrollmentService;
import com.enroll.service.FirebaseClient;

import java.net.BindException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Main entry point for the Course Registration & Enrollment System.
 */
public class Main {
    public static void main(String[] args) throws Exception {
        int port = 8080;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.trim().isEmpty()) {
            try {
                port = Integer.parseInt(envPort.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException ignored) {
            }
        }

        Path projectRoot = Paths.get("").toAbsolutePath();
        Path webRoot = projectRoot.resolve("web");
        Path dataDir = projectRoot.resolve("data");

        String os = System.getProperty("os.name", "").toLowerCase();
        String cBinaryName = os.contains("win") ? "enrollment_engine.exe" : "enrollment_engine";
        Path cEnginePath = projectRoot.resolve("c").resolve(cBinaryName);

        CEngineBridge cBridge = new CEngineBridge(cEnginePath.toString());
        FirebaseClient firebaseClient = new FirebaseClient(dataDir);
        EnrollmentService service = new EnrollmentService(cBridge, firebaseClient);

        WebServer server = new WebServer(port, webRoot, service);
        try {
            server.start();
        } catch (BindException e) {
            System.err.println("ERROR: Port " + port + " is already in use.");
            System.err.println("       If EduEnroll is already running, open http://localhost:" + port);
            System.err.println("       Or launch on another port: .\\build-and-run.ps1 -Port " + (port + 1));
            System.exit(1);
        }
    }
}
