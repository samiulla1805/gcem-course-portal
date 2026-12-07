package com.enroll.service;

import com.enroll.model.Course;
import com.enroll.model.Student;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bridge between Java backend and the compiled native C enrollment engine (enrollment_engine.exe).
 * Delegates password hashing, seat/duplicate verification, roster formatting, and capacity audits to C.
 */
public class CEngineBridge {
    private final String executablePath;

    public CEngineBridge(String executablePath) {
        this.executablePath = executablePath;
    }

    public boolean isAvailable() {
        File f = new File(executablePath);
        return f.exists() && f.isFile();
    }

    public String getExecutablePath() {
        return executablePath;
    }

    public String hashPassword(String rawPassword) {
        List<String> args = new ArrayList<>();
        args.add(executablePath);
        args.add("hash");
        args.add(rawPassword);

        ExecResult res = runProcess(args);
        if (res.exitCode == 0 && !res.output.trim().isEmpty()) {
            return res.output.trim();
        }
        // Fallback deterministic hash if binary is temporarily unavailable
        return Integer.toHexString(("EDU_ENROLL_2026::" + rawPassword).hashCode());
    }

    public Map<String, String> validateEnrollment(int currentEnrolled, int maxSeats, boolean isDuplicate) {
        List<String> args = new ArrayList<>();
        args.add(executablePath);
        args.add("validate");
        args.add(String.valueOf(currentEnrolled));
        args.add(String.valueOf(maxSeats));
        args.add(isDuplicate ? "1" : "0");

        ExecResult res = runProcess(args);
        return parseKeyValuePipe(res.output);
    }

    public String generateCourseRosterReport(Course course, ArrayList<Student> enrolledStudents,
                                             HashMap<String, String> enrolledAtMap) {
        List<String> args = new ArrayList<>();
        args.add(executablePath);
        args.add("roster");
        args.add(course.getCourseCode());
        args.add(course.getTitle());
        args.add(String.valueOf(course.getMaxSeats()));

        for (Student s : enrolledStudents) {
            String ts = enrolledAtMap.getOrDefault(s.getStudentId(), "N/A");
            String safeName = s.getName().replace("|", " ");
            String safeEmail = s.getEmail().replace("|", " ");
            args.add(s.getStudentId() + "|" + safeName + "|" + safeEmail + "|" + ts);
        }

        ExecResult res = runProcess(args);
        return res.output;
    }

    public Map<String, String> runCapacityAudit(ArrayList<Course> courses) {
        List<String> args = new ArrayList<>();
        args.add(executablePath);
        args.add("audit");

        for (Course c : courses) {
            args.add(c.getCourseCode() + ":" + c.getEnrolledCount() + ":" + c.getMaxSeats());
        }

        ExecResult res = runProcess(args);
        return parseKeyValuePipe(res.output);
    }

    private Map<String, String> parseKeyValuePipe(String line) {
        Map<String, String> result = new HashMap<>();
        if (line == null || line.trim().isEmpty()) return result;
        String firstLine = line.trim().split("\\r?\\n")[0];
        String[] pairs = firstLine.split("\\|");
        for (String pair : pairs) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                result.put(pair.substring(0, idx).trim(), pair.substring(idx + 1).trim());
            }
        }
        return result;
    }

    private ExecResult runProcess(List<String> command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append("\n");
                }
            }
            int code = process.waitFor();
            return new ExecResult(code, out.toString());
        } catch (Exception e) {
            return new ExecResult(-1, "STATUS=ERROR|MESSAGE=" + e.getMessage());
        }
    }

    private static class ExecResult {
        final int exitCode;
        final String output;

        ExecResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }
}
