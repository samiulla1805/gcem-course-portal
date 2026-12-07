package com.enroll.server;

import com.enroll.exception.AuthenticationException;
import com.enroll.exception.CourseFullException;
import com.enroll.exception.CourseNotFoundException;
import com.enroll.exception.DuplicateRegistrationException;
import com.enroll.model.Student;
import com.enroll.service.EnrollmentService;
import com.enroll.util.JsonUtil;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Built-in Java HTTP server providing REST API endpoints and serving the mobile-view website.
 */
public class WebServer {
    private final int port;
    private final Path webRoot;
    private final EnrollmentService service;
    private HttpServer server;

    public WebServer(int port, Path webRoot, EnrollmentService service) {
        this.port = port;
        this.webRoot = webRoot;
        this.service = service;
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/", this::handleApi);
        server.createContext("/", this::handleStatic);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("============================================================");
        System.out.println(" EduEnroll - Course Registration & Enrollment System");
        System.out.println(" Running at: http://localhost:" + port);
        System.out.println(" Mobile UI : " + webRoot.toAbsolutePath());
        System.out.println(" Firebase  : " + service.getFirebaseClient().getStatus().get("lastSyncStatus"));
        System.out.println("============================================================");
    }

    private void handleApi(HttpExchange ex) throws IOException {
        addCorsHeaders(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            return;
        }

        String method = ex.getRequestMethod().toUpperCase();
        String path = ex.getRequestURI().getPath();
        String query = ex.getRequestURI().getRawQuery();

        try {
            // GET /api/health
            if ("GET".equals(method) && "/api/health".equals(path)) {
                Map<String, Object> health = new LinkedHashMap<>();
                health.put("status", "UP");
                health.put("service", "EduEnroll");
                health.put("port", port);
                sendSuccess(ex, 200, health);
                return;
            }

            // POST /api/auth/register & POST /api/students (Admin-only student creation)
            if ("POST".equals(method) && ("/api/auth/register".equals(path) || "/api/students".equals(path))) {
                Student current = service.authenticateToken(extractBearerToken(ex));
                if (!"ADMIN".equalsIgnoreCase(current.getRole())) {
                    throw new AuthenticationException("Only the Administrator account can create student accounts.");
                }
                Map<String, Object> body = readJsonBody(ex);
                Map<String, Object> data = service.registerStudent(
                        JsonUtil.getString(body, "name", ""),
                        JsonUtil.getString(body, "usn", JsonUtil.getString(body, "studentId", "")),
                        JsonUtil.getString(body, "email", ""),
                        JsonUtil.getString(body, "password", ""),
                        JsonUtil.getString(body, "department", "Computer Science & Engineering"),
                        JsonUtil.getString(body, "role", "STUDENT")
                );
                sendSuccess(ex, 201, data);
                return;
            }

            // POST /api/auth/login
            if ("POST".equals(method) && "/api/auth/login".equals(path)) {
                Map<String, Object> body = readJsonBody(ex);
                String identifier = JsonUtil.getString(body, "identifier",
                        JsonUtil.getString(body, "email", ""));
                Map<String, Object> data = service.login(
                        identifier,
                        JsonUtil.getString(body, "password", "")
                );
                sendSuccess(ex, 200, data);
                return;
            }

            // POST /api/auth/logout
            if ("POST".equals(method) && "/api/auth/logout".equals(path)) {
                service.logout(extractBearerToken(ex));
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("loggedOut", true);
                sendSuccess(ex, 200, data);
                return;
            }

            // GET /api/auth/me
            if ("GET".equals(method) && "/api/auth/me".equals(path)) {
                Student current = service.authenticateToken(extractBearerToken(ex));
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("studentId", current.getStudentId());
                data.put("usn", current.getStudentId());
                data.put("name", current.getName());
                data.put("email", current.getEmail());
                data.put("department", current.getDepartment());
                data.put("role", current.getRole());
                sendSuccess(ex, 200, data);
                return;
            }

            // GET /api/courses
            if ("GET".equals(method) && "/api/courses".equals(path)) {
                Student current = null;
                String token = extractBearerToken(ex);
                if (token != null && !token.isEmpty()) {
                    try {
                        current = service.authenticateToken(token);
                    } catch (AuthenticationException ignored) {
                    }
                }
                String studentId = current != null ? current.getStudentId() : null;
                boolean isAdmin = current != null && "ADMIN".equalsIgnoreCase(current.getRole());

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("courses", service.getAllCourses(studentId));
                if (current != null) {
                    data.put("myStats", service.getStudentStats(studentId));
                }
                if (isAdmin) {
                    data.put("audit", service.getSystemAudit());
                }
                sendSuccess(ex, 200, data);
                return;
            }

            // POST /api/courses (Admin creates course)
            if ("POST".equals(method) && "/api/courses".equals(path)) {
                requireAdmin(ex);
                Map<String, Object> body = readJsonBody(ex);
                Map<String, Object> course = service.addCourse(
                        JsonUtil.getString(body, "courseCode", ""),
                        JsonUtil.getString(body, "title", ""),
                        JsonUtil.getString(body, "instructor", ""),
                        JsonUtil.getString(body, "department", ""),
                        JsonUtil.getString(body, "schedule", ""),
                        JsonUtil.getInt(body, "credits", 3),
                        JsonUtil.getInt(body, "maxSeats", 60)
                );
                sendSuccess(ex, 201, course);
                return;
            }

            // PUT /api/courses/{code} (Admin updates course)
            if ("PUT".equals(method) && path.startsWith("/api/courses/") && !path.endsWith("/students")) {
                requireAdmin(ex);
                String code = URLDecoder.decode(path.substring("/api/courses/".length()), StandardCharsets.UTF_8);
                Map<String, Object> body = readJsonBody(ex);
                Map<String, Object> course = service.updateCourse(
                        code,
                        JsonUtil.getString(body, "title", ""),
                        JsonUtil.getString(body, "instructor", ""),
                        JsonUtil.getString(body, "department", ""),
                        JsonUtil.getString(body, "schedule", ""),
                        JsonUtil.getInt(body, "credits", 3),
                        JsonUtil.getInt(body, "maxSeats", 60)
                );
                sendSuccess(ex, 200, course);
                return;
            }

            // DELETE /api/courses/{code} (Admin deletes course)
            if ("DELETE".equals(method) && path.startsWith("/api/courses/") && !path.endsWith("/students")) {
                requireAdmin(ex);
                String code = URLDecoder.decode(path.substring("/api/courses/".length()), StandardCharsets.UTF_8);
                sendSuccess(ex, 200, service.deleteCourse(code));
                return;
            }

            // GET /api/students (Admin lists all students)
            if ("GET".equals(method) && "/api/students".equals(path)) {
                requireAdmin(ex);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("students", service.getAllStudentsForAdmin());
                sendSuccess(ex, 200, data);
                return;
            }

            // PUT /api/students/{usn} (Admin updates student & login password)
            if ("PUT".equals(method) && path.startsWith("/api/students/")) {
                requireAdmin(ex);
                String usn = URLDecoder.decode(path.substring("/api/students/".length()), StandardCharsets.UTF_8);
                Map<String, Object> body = readJsonBody(ex);
                Map<String, Object> updated = service.updateStudentByAdmin(
                        usn,
                        JsonUtil.getString(body, "name", ""),
                        JsonUtil.getString(body, "email", ""),
                        JsonUtil.getString(body, "department", ""),
                        JsonUtil.getString(body, "password", "")
                );
                sendSuccess(ex, 200, updated);
                return;
            }

            // DELETE /api/students/{usn} (Admin deletes student)
            if ("DELETE".equals(method) && path.startsWith("/api/students/")) {
                requireAdmin(ex);
                String usn = URLDecoder.decode(path.substring("/api/students/".length()), StandardCharsets.UTF_8);
                sendSuccess(ex, 200, service.deleteStudentByAdmin(usn));
                return;
            }

            // POST /api/enroll (Student/User self-enroll)
            if ("POST".equals(method) && "/api/enroll".equals(path)) {
                Student current = service.authenticateToken(extractBearerToken(ex));
                Map<String, Object> body = readJsonBody(ex);
                String courseCode = JsonUtil.getString(body, "courseCode", "");
                Map<String, Object> result = service.enrollStudent(current, courseCode);
                sendSuccess(ex, 200, result);
                return;
            }

            // POST /api/drop (Student/User self-drop)
            if ("POST".equals(method) && "/api/drop".equals(path)) {
                Student current = service.authenticateToken(extractBearerToken(ex));
                Map<String, Object> body = readJsonBody(ex);
                String courseCode = JsonUtil.getString(body, "courseCode", "");
                Map<String, Object> result = service.dropCourse(current, courseCode);
                sendSuccess(ex, 200, result);
                return;
            }

            // POST /api/admin/enroll (Admin enrolls any student USN)
            if ("POST".equals(method) && "/api/admin/enroll".equals(path)) {
                requireAdmin(ex);
                Map<String, Object> body = readJsonBody(ex);
                Map<String, Object> res = service.enrollStudentByUsn(
                        JsonUtil.getString(body, "usn", ""),
                        JsonUtil.getString(body, "courseCode", "")
                );
                sendSuccess(ex, 200, res);
                return;
            }

            // POST /api/admin/drop (Admin removes any student USN from course)
            if ("POST".equals(method) && "/api/admin/drop".equals(path)) {
                requireAdmin(ex);
                Map<String, Object> body = readJsonBody(ex);
                Map<String, Object> res = service.dropCourseByUsn(
                        JsonUtil.getString(body, "usn", ""),
                        JsonUtil.getString(body, "courseCode", "")
                );
                sendSuccess(ex, 200, res);
                return;
            }

            // GET /api/enrollments (Student sees strictly their own; Admin can view all or ?mine=true)
            if ("GET".equals(method) && "/api/enrollments".equals(path)) {
                Student current = service.authenticateToken(extractBearerToken(ex));
                boolean isAdmin = "ADMIN".equalsIgnoreCase(current.getRole());
                boolean mineOnly = !isAdmin || (query != null && query.contains("mine=true"));
                String filterId = mineOnly ? current.getStudentId() : null;
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("records", service.getEnrollmentRecords(filterId));
                sendSuccess(ex, 200, data);
                return;
            }

            // DELETE /api/enrollments/{id} (Admin deletes enrollment record)
            if ("DELETE".equals(method) && path.startsWith("/api/enrollments/")) {
                requireAdmin(ex);
                String id = URLDecoder.decode(path.substring("/api/enrollments/".length()), StandardCharsets.UTF_8);
                sendSuccess(ex, 200, service.deleteEnrollmentRecord(id));
                return;
            }

            // GET /api/courses/{code}/students (Admin only)
            if ("GET".equals(method) && path.startsWith("/api/courses/") && path.endsWith("/students")) {
                requireAdmin(ex);
                String code = path.substring("/api/courses/".length(), path.length() - "/students".length());
                code = URLDecoder.decode(code, StandardCharsets.UTF_8);
                Map<String, Object> roster = service.getCourseWiseStudentList(code);
                sendSuccess(ex, 200, roster);
                return;
            }

            // GET /api/system/audit (Admin only)
            if ("GET".equals(method) && "/api/system/audit".equals(path)) {
                requireAdmin(ex);
                sendSuccess(ex, 200, service.getSystemAudit());
                return;
            }

            // POST /api/firebase/config (Admin only)
            if ("POST".equals(method) && "/api/firebase/config".equals(path)) {
                requireAdmin(ex);
                Map<String, Object> body = readJsonBody(ex);
                String dbUrl = JsonUtil.getString(body, "databaseUrl", "");
                String authSecret = JsonUtil.getString(body, "authSecret", "");
                Map<String, Object> status = service.configureFirebase(dbUrl, authSecret);
                sendSuccess(ex, 200, status);
                return;
            }

            sendError(ex, 404, "EndpointNotFound", "API endpoint not found: " + method + " " + path);

        } catch (DuplicateRegistrationException e) {
            sendError(ex, 409, "DuplicateRegistrationException", e.getMessage());
        } catch (CourseFullException e) {
            sendError(ex, 409, "CourseFullException", e.getMessage());
        } catch (CourseNotFoundException e) {
            sendError(ex, 404, "CourseNotFoundException", e.getMessage());
        } catch (AuthenticationException e) {
            sendError(ex, 401, "AuthenticationException", e.getMessage());
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, "ValidationException", e.getMessage());
        } catch (Exception e) {
            sendError(ex, 500, e.getClass().getSimpleName(), "Server error: " + e.getMessage());
        }
    }

    private void handleStatic(HttpExchange ex) throws IOException {
        String rawPath = ex.getRequestURI().getPath();
        if (rawPath == null || "/".equals(rawPath)) {
            rawPath = "/index.html";
        }
        // Prevent path traversal
        Path resolved = webRoot.resolve(rawPath.substring(1)).normalize();
        if (!resolved.startsWith(webRoot.normalize()) || !Files.exists(resolved) || Files.isDirectory(resolved)) {
            resolved = webRoot.resolve("index.html");
        }

        byte[] content = Files.readAllBytes(resolved);
        Headers headers = ex.getResponseHeaders();
        headers.set("Content-Type", getContentType(resolved.toString()));
        headers.set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, content.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(content);
        }
    }

    private Student requireAdmin(HttpExchange ex) throws AuthenticationException {
        Student current = service.authenticateToken(extractBearerToken(ex));
        if (!"ADMIN".equalsIgnoreCase(current.getRole())) {
            throw new AuthenticationException("Administrator access required.");
        }
        return current;
    }

    private Map<String, Object> readJsonBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            byte[] bytes = is.readAllBytes();
            String text = new String(bytes, StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                return new LinkedHashMap<>();
            }
            return JsonUtil.parseObject(text);
        }
    }

    private String extractBearerToken(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7).trim();
        }
        return "";
    }

    private void sendSuccess(HttpExchange ex, int status, Object data) throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("success", true);
        payload.put("data", data);
        sendJson(ex, status, payload);
    }

    private void sendError(HttpExchange ex, int status, String exceptionType, String message) throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("success", false);
        payload.put("exception", exceptionType);
        payload.put("error", message);
        sendJson(ex, status, payload);
    }

    private void sendJson(HttpExchange ex, int status, Object payload) throws IOException {
        byte[] bytes = JsonUtil.toJson(payload).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void addCorsHeaders(HttpExchange ex) {
        Headers h = ex.getResponseHeaders();
        h.set("Access-Control-Allow-Origin", "*");
        h.set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        h.set("Access-Control-Allow-Headers", "Content-Type, Authorization");
    }

    private String getContentType(String filename) {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".html")) return "text/html; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".json")) return "application/json; charset=utf-8";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }
}
