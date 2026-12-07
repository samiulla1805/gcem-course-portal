package com.enroll.service;

import com.enroll.exception.AuthenticationException;
import com.enroll.exception.CourseFullException;
import com.enroll.exception.CourseNotFoundException;
import com.enroll.exception.DuplicateRegistrationException;
import com.enroll.model.Course;
import com.enroll.model.Enrollment;
import com.enroll.model.Student;
import com.enroll.util.JsonUtil;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Core Course Registration & Enrollment Service.
 *
 * Demonstrates core Java concepts:
 * - HashMap<String, Course> for O(1) course catalog lookup
 * - HashMap<String, Student> for student registry lookup
 * - HashMap<String, ArrayList<Student>> for course-wise student lists
 * - ArrayList<Enrollment> for maintaining chronological enrollment records
 * - Custom Exceptions: CourseFullException, DuplicateRegistrationException,
 *   CourseNotFoundException, AuthenticationException
 * - Native C Engine integration (CEngineBridge) + Firebase Database sync (FirebaseClient)
 */
public final class EnrollmentService {

    // Core Java Collections
    private final HashMap<String, Course> courseCatalog = new HashMap<>();
    private final HashMap<String, Student> studentByEmail = new HashMap<>();
    private final HashMap<String, Student> studentById = new HashMap<>();
    private final HashMap<String, ArrayList<Student>> courseWiseStudentLists = new HashMap<>();
    private final ArrayList<Enrollment> enrollmentRecords = new ArrayList<>();
    private final HashMap<String, String> activeSessions = new HashMap<>(); // token -> email

    private final CEngineBridge cEngine;
    private final FirebaseClient firebaseClient;

    public EnrollmentService(CEngineBridge cEngine, FirebaseClient firebaseClient) {
        this.cEngine = cEngine;
        this.firebaseClient = firebaseClient;
        loadOrInitializeData();
    }

    public synchronized void loadOrInitializeData() {
        courseCatalog.clear();
        studentByEmail.clear();
        studentById.clear();
        courseWiseStudentLists.clear();
        enrollmentRecords.clear();

        Map<String, Object> snapshot = firebaseClient.loadSnapshot();
        if (snapshot != null && snapshot.containsKey("courses") && snapshot.containsKey("students")) {
            hydrateFromSnapshot(snapshot);
            if (!courseCatalog.isEmpty() && !studentByEmail.isEmpty()) {
                if (firebaseClient.isRemoteEmptyOnLastRead()) {
                    persistToFirebase();
                }
                return;
            }
        }
        seedInitialData();
        persistToFirebase();
    }

    @SuppressWarnings("unchecked")
    private void hydrateFromSnapshot(Map<String, Object> snapshot) {
        Object studentsObj = snapshot.get("students");
        if (studentsObj instanceof Map) {
            for (Object val : ((Map<String, Object>) studentsObj).values()) {
                if (val instanceof Map) {
                    Map<String, Object> m = (Map<String, Object>) val;
                    Student s = new Student(
                            JsonUtil.getString(m, "studentId", ""),
                            JsonUtil.getString(m, "name", ""),
                            JsonUtil.getString(m, "email", "").toLowerCase(),
                            JsonUtil.getString(m, "department", "General"),
                            JsonUtil.getString(m, "role", "STUDENT"),
                            JsonUtil.getString(m, "passwordHash", ""),
                            JsonUtil.getString(m, "createdAt", Instant.now().toString())
                    );
                    if (!s.getEmail().isEmpty()) {
                        studentByEmail.put(s.getEmail(), s);
                        studentById.put(s.getStudentId(), s);
                    }
                }
            }
        }

        Object coursesObj = snapshot.get("courses");
        if (coursesObj instanceof Map) {
            for (Object val : ((Map<String, Object>) coursesObj).values()) {
                if (val instanceof Map) {
                    Map<String, Object> m = (Map<String, Object>) val;
                    Course c = new Course(
                            JsonUtil.getString(m, "courseCode", ""),
                            JsonUtil.getString(m, "title", ""),
                            JsonUtil.getString(m, "instructor", ""),
                            JsonUtil.getString(m, "department", ""),
                            JsonUtil.getString(m, "schedule", ""),
                            JsonUtil.getInt(m, "credits", 3),
                            JsonUtil.getInt(m, "maxSeats", 30),
                            0
                    );
                    if (!c.getCourseCode().isEmpty()) {
                        courseCatalog.put(c.getCourseCode(), c);
                        courseWiseStudentLists.put(c.getCourseCode(), new ArrayList<>());
                    }
                }
            }
        }

        Object enrollmentsObj = snapshot.get("enrollments");
        List<Object> rawList = new ArrayList<>();
        if (enrollmentsObj instanceof List) {
            rawList.addAll((List<Object>) enrollmentsObj);
        } else if (enrollmentsObj instanceof Map) {
            rawList.addAll(((Map<String, Object>) enrollmentsObj).values());
        }

        for (Object item : rawList) {
            if (item instanceof Map) {
                Map<String, Object> m = (Map<String, Object>) item;
                Enrollment e = new Enrollment(
                        JsonUtil.getString(m, "enrollmentId", "ENR-" + UUID.randomUUID().toString().substring(0, 6)),
                        JsonUtil.getString(m, "studentId", ""),
                        JsonUtil.getString(m, "studentName", ""),
                        JsonUtil.getString(m, "studentEmail", "").toLowerCase(),
                        JsonUtil.getString(m, "courseCode", ""),
                        JsonUtil.getString(m, "courseTitle", ""),
                        JsonUtil.getString(m, "enrolledAt", Instant.now().toString()),
                        JsonUtil.getString(m, "status", "ACTIVE")
                );
                enrollmentRecords.add(e);

                if ("ACTIVE".equalsIgnoreCase(e.getStatus())) {
                    Course c = courseCatalog.get(e.getCourseCode());
                    Student s = studentById.get(e.getStudentId());
                    if (c != null && s != null) {
                        ArrayList<Student> list = courseWiseStudentLists.computeIfAbsent(c.getCourseCode(), k -> new ArrayList<>());
                        boolean exists = list.stream().anyMatch(st -> st.getStudentId().equals(s.getStudentId()));
                        if (!exists) {
                            list.add(s);
                            c.incrementEnrolled();
                        }
                    }
                }
            }
        }
    }

    private void seedInitialData() {
        String now = Instant.now().toString();

        // Seed only the single Administrator account (passwords hashed by C engine)
        Student admin = new Student("1GD25CS126", "Samiulla", "1gd25cs126@gcem.edu.in",
                "Computer Science & Engineering", "ADMIN", cEngine.hashPassword("SAM050506"), now);
        studentByEmail.put(admin.getEmail(), admin);
        studentById.put(admin.getStudentId(), admin);

        // Seed Gopalan College of Engineering and Management (GCEM) courses with 0 enrollments
        Course[] courses = new Course[]{
                new Course("BCS306A", "Object Oriented Programming with Java", "Dept. of CSE", "Computer Science & Engineering", "Mon/Wed 09:00 AM", 4, 60, 0),
                new Course("BCS304", "Data Structures and Applications", "Dept. of CSE", "Computer Science & Engineering", "Tue/Thu 10:00 AM", 4, 60, 0),
                new Course("BCS302", "Digital Design & Computer Organization", "Dept. of CSE", "Computer Science & Engineering", "Mon/Wed 11:15 AM", 4, 60, 0),
                new Course("BCS303", "Operating Systems", "Dept. of CSE", "Computer Science & Engineering", "Tue/Thu 02:00 PM", 4, 60, 0),
                new Course("BAI301", "Artificial Intelligence Foundations", "Dept. of AIML", "Artificial Intelligence & ML", "Fri 10:00 AM", 3, 45, 0),
                new Course("BCS358D", "Data Visualization with Python", "Dept. of Data Science", "Data Science", "Fri 02:00 PM", 2, 30, 0)
        };

        for (Course c : courses) {
            courseCatalog.put(c.getCourseCode(), c);
            courseWiseStudentLists.put(c.getCourseCode(), new ArrayList<>());
        }
    }

    private String nextEnrollmentId() {
        int maxNum = 1000;
        for (Enrollment e : enrollmentRecords) {
            String id = e.getEnrollmentId();
            if (id != null && id.startsWith("ENR-")) {
                try {
                    int n = Integer.parseInt(id.substring(4));
                    if (n > maxNum) {
                        maxNum = n;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return "ENR-" + (maxNum + 1);
    }

    // ==================== AUTHENTICATION ====================

    public synchronized Map<String, Object> registerStudent(String name, String usnInput, String email, String password,
                                                          String department, String role) throws AuthenticationException {
        if ("ADMIN".equalsIgnoreCase(role)) {
            throw new AuthenticationException("Creating Administrator accounts is not allowed.");
        }

        String cleanEmail = email == null ? "" : email.trim().toLowerCase();
        String cleanName = name == null ? "" : name.trim();
        String cleanDept = (department == null || department.trim().isEmpty())
                ? "Computer Science & Engineering"
                : department.trim();
        String cleanUsn = usnInput == null ? "" : usnInput.trim().toUpperCase().replaceAll("\\s+", "");

        if (cleanName.length() < 2) {
            throw new AuthenticationException("Please enter the student's full name (at least 2 characters).");
        }
        if (!cleanUsn.matches("^1GD\\d{2}[A-Z]{2,3}\\d{3}$")) {
            throw new AuthenticationException(
                    "Invalid USN format. Must start with 1GD followed by 2-digit year, branch code, and 3-digit roll number.");
        }
        if (studentById.containsKey(cleanUsn)) {
            throw new AuthenticationException("A student with USN " + cleanUsn + " is already registered.");
        }
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            throw new AuthenticationException("Please enter a valid email address.");
        }
        if (password == null || password.length() < 4) {
            throw new AuthenticationException("Password must be at least 4 characters long.");
        }
        if (studentByEmail.containsKey(cleanEmail)) {
            throw new AuthenticationException("An account with email " + cleanEmail + " already exists.");
        }

        // Delegate password hashing to compiled C engine
        String hashedPassword = cEngine.hashPassword(password);
        Student student = new Student(cleanUsn, cleanName, cleanEmail, cleanDept, "STUDENT",
                hashedPassword, Instant.now().toString());

        studentByEmail.put(cleanEmail, student);
        studentById.put(cleanUsn, student);
        persistToFirebase();

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("user", studentToMap(student));
        return resp;
    }

    public synchronized Map<String, Object> login(String identifier, String password) throws AuthenticationException {
        String clean = identifier == null ? "" : identifier.trim();
        Student student = studentByEmail.get(clean.toLowerCase());
        if (student == null) {
            student = studentById.get(clean.toUpperCase());
        }
        if (student == null) {
            throw new AuthenticationException("No account found matching that email or USN.");
        }
        String inputHash = cEngine.hashPassword(password == null ? "" : password);
        if (!inputHash.equals(student.getPasswordHash())) {
            throw new AuthenticationException("Incorrect password. Please try again.");
        }

        String token = createSession(student);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("token", token);
        resp.put("user", studentToMap(student));
        return resp;
    }

    public synchronized Student authenticateToken(String token) throws AuthenticationException {
        if (token == null || token.trim().isEmpty()) {
            throw new AuthenticationException("Missing authentication token. Please sign in.");
        }
        String email = activeSessions.get(token.trim());
        if (email == null || !studentByEmail.containsKey(email)) {
            throw new AuthenticationException("Session expired or invalid. Please sign in again.");
        }
        return studentByEmail.get(email);
    }

    public synchronized void logout(String token) {
        if (token != null) {
            activeSessions.remove(token.trim());
        }
    }

    private String createSession(Student student) {
        String token = UUID.randomUUID().toString();
        activeSessions.put(token, student.getEmail());
        return token;
    }

    // ==================== COURSE MANAGEMENT ====================

    public synchronized ArrayList<Map<String, Object>> getAllCourses(String currentStudentId) {
        ArrayList<Course> sorted = new ArrayList<>(courseCatalog.values());
        sorted.sort(Comparator.comparing(Course::getCourseCode));

        ArrayList<Map<String, Object>> out = new ArrayList<>();
        for (Course c : sorted) {
            out.add(courseToMap(c, currentStudentId));
        }
        return out;
    }

    public synchronized Map<String, Object> getStudentStats(String studentId) {
        int enrolledCourses = 0;
        int enrolledCredits = 0;
        int availableCourses = 0;
        for (Course c : courseCatalog.values()) {
            if (!c.isFull()) {
                availableCourses++;
            }
            if (studentId != null && !studentId.isEmpty()) {
                ArrayList<Student> list = courseWiseStudentLists.get(c.getCourseCode());
                if (list != null) {
                    for (Student s : list) {
                        if (s.getStudentId().equals(studentId)) {
                            enrolledCourses++;
                            enrolledCredits += c.getCredits();
                            break;
                        }
                    }
                }
            }
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("enrolledCourses", enrolledCourses);
        stats.put("enrolledCredits", enrolledCredits);
        stats.put("availableCourses", availableCourses);
        return stats;
    }

    public synchronized Map<String, Object> addCourse(String code, String title, String instructor,
                                                      String department, String schedule, int credits, int maxSeats)
            throws AuthenticationException {
        String cleanCode = code == null ? "" : code.trim().toUpperCase();
        if (cleanCode.isEmpty() || title == null || title.trim().isEmpty()) {
            throw new AuthenticationException("Course code and title are required.");
        }
        if (courseCatalog.containsKey(cleanCode)) {
            throw new AuthenticationException("Course " + cleanCode + " already exists in the catalog.");
        }
        if (maxSeats < 1 || maxSeats > 500) {
            throw new AuthenticationException("Max seats must be between 1 and 500.");
        }

        Course course = new Course(
                cleanCode,
                title.trim(),
                (instructor == null || instructor.trim().isEmpty()) ? "TBA Faculty" : instructor.trim(),
                (department == null || department.trim().isEmpty()) ? "General Studies" : department.trim(),
                (schedule == null || schedule.trim().isEmpty()) ? "Flexible Schedule" : schedule.trim(),
                Math.max(1, Math.min(6, credits)),
                maxSeats,
                0
        );
        courseCatalog.put(cleanCode, course);
        courseWiseStudentLists.put(cleanCode, new ArrayList<>());
        persistToFirebase();

        return courseToMap(course, null);
    }

    public synchronized Map<String, Object> updateCourse(String code, String title, String instructor,
                                                         String department, String schedule, int credits, int maxSeats)
            throws CourseNotFoundException {
        String cleanCode = code == null ? "" : code.trim().toUpperCase();
        Course course = courseCatalog.get(cleanCode);
        if (course == null) {
            throw new CourseNotFoundException(cleanCode);
        }
        if (title == null || title.trim().isEmpty()) {
            throw new IllegalArgumentException("Course title is required.");
        }
        if (maxSeats < course.getEnrolledCount()) {
            throw new IllegalArgumentException(
                    "Max seats (" + maxSeats + ") cannot be less than currently enrolled students (" + course.getEnrolledCount() + ").");
        }
        if (maxSeats < 1 || maxSeats > 500) {
            throw new IllegalArgumentException("Max seats must be between 1 and 500.");
        }

        String cleanTitle = title.trim();
        course.setTitle(cleanTitle);
        course.setInstructor((instructor == null || instructor.trim().isEmpty()) ? "TBA Faculty" : instructor.trim());
        course.setDepartment((department == null || department.trim().isEmpty()) ? "General Studies" : department.trim());
        course.setSchedule((schedule == null || schedule.trim().isEmpty()) ? "Flexible Schedule" : schedule.trim());
        course.setCredits(Math.max(1, Math.min(6, credits)));
        course.setMaxSeats(maxSeats);

        for (Enrollment e : enrollmentRecords) {
            if (cleanCode.equals(e.getCourseCode())) {
                e.setCourseTitle(cleanTitle);
            }
        }
        persistToFirebase();
        return courseToMap(course, null);
    }

    public synchronized Map<String, Object> deleteCourse(String code) throws CourseNotFoundException {
        String cleanCode = code == null ? "" : code.trim().toUpperCase();
        Course removed = courseCatalog.remove(cleanCode);
        if (removed == null) {
            throw new CourseNotFoundException(cleanCode);
        }
        courseWiseStudentLists.remove(cleanCode);
        enrollmentRecords.removeIf(e -> cleanCode.equals(e.getCourseCode()));
        persistToFirebase();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deletedCourse", cleanCode);
        return out;
    }

    // ==================== ADMIN STUDENT & RECORD MANAGEMENT ====================

    public synchronized ArrayList<Map<String, Object>> getAllStudentsForAdmin() {
        ArrayList<Student> list = new ArrayList<>();
        for (Student s : studentById.values()) {
            if (!"ADMIN".equalsIgnoreCase(s.getRole())) {
                list.add(s);
            }
        }
        list.sort(Comparator.comparing(Student::getStudentId));

        ArrayList<Map<String, Object>> out = new ArrayList<>();
        for (Student s : list) {
            Map<String, Object> m = studentToMap(s);
            Map<String, Object> stats = getStudentStats(s.getStudentId());
            m.put("enrolledCourses", stats.get("enrolledCourses"));
            m.put("enrolledCredits", stats.get("enrolledCredits"));
            out.add(m);
        }
        return out;
    }

    public synchronized Map<String, Object> updateStudentByAdmin(String usn, String name, String email,
                                                                   String department, String newPassword)
            throws AuthenticationException {
        String cleanUsn = usn == null ? "" : usn.trim().toUpperCase();
        Student student = studentById.get(cleanUsn);
        if (student == null) {
            throw new AuthenticationException("Student with USN " + cleanUsn + " was not found.");
        }
        if ("ADMIN".equalsIgnoreCase(student.getRole())) {
            throw new AuthenticationException("Administrator account cannot be modified here.");
        }

        String cleanName = name == null ? "" : name.trim();
        String cleanEmail = email == null ? "" : email.trim().toLowerCase();
        String cleanDept = (department == null || department.trim().isEmpty())
                ? student.getDepartment()
                : department.trim();

        if (cleanName.length() < 2) {
            throw new IllegalArgumentException("Student full name must be at least 2 characters.");
        }
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            throw new IllegalArgumentException("Please enter a valid email address.");
        }

        String oldEmail = student.getEmail();
        if (!oldEmail.equals(cleanEmail)) {
            if (studentByEmail.containsKey(cleanEmail)) {
                throw new IllegalArgumentException("Email " + cleanEmail + " is already used by another account.");
            }
            studentByEmail.remove(oldEmail);
            student.setEmail(cleanEmail);
            studentByEmail.put(cleanEmail, student);

            // Update active sessions pointing to old email
            for (Map.Entry<String, String> entry : activeSessions.entrySet()) {
                if (oldEmail.equals(entry.getValue())) {
                    entry.setValue(cleanEmail);
                }
            }
        }

        student.setName(cleanName);
        student.setDepartment(cleanDept);

        if (newPassword != null && !newPassword.isEmpty()) {
            if (newPassword.length() < 4) {
                throw new IllegalArgumentException("Password must be at least 4 characters long.");
            }
            student.setPasswordHash(cEngine.hashPassword(newPassword));
        }

        for (Enrollment e : enrollmentRecords) {
            if (cleanUsn.equals(e.getStudentId())) {
                e.setStudentName(cleanName);
                e.setStudentEmail(cleanEmail);
            }
        }

        persistToFirebase();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("user", studentToMap(student));
        return res;
    }

    public synchronized Map<String, Object> deleteStudentByAdmin(String usn) throws AuthenticationException {
        String cleanUsn = usn == null ? "" : usn.trim().toUpperCase();
        Student student = studentById.get(cleanUsn);
        if (student == null) {
            throw new AuthenticationException("Student with USN " + cleanUsn + " was not found.");
        }
        if ("ADMIN".equalsIgnoreCase(student.getRole())) {
            throw new IllegalArgumentException("Administrator account cannot be deleted.");
        }

        // Remove from all courses and adjust seat counts
        for (Map.Entry<String, ArrayList<Student>> entry : courseWiseStudentLists.entrySet()) {
            boolean removed = entry.getValue().removeIf(st -> cleanUsn.equals(st.getStudentId()));
            if (removed) {
                Course c = courseCatalog.get(entry.getKey());
                if (c != null) {
                    c.decrementEnrolled();
                }
            }
        }

        enrollmentRecords.removeIf(e -> cleanUsn.equals(e.getStudentId()));

        String email = student.getEmail();
        activeSessions.entrySet().removeIf(e -> email.equals(e.getValue()));
        studentByEmail.remove(email);
        studentById.remove(cleanUsn);
        persistToFirebase();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deletedUsn", cleanUsn);
        return out;
    }

    public synchronized Map<String, Object> enrollStudentByUsn(String usn, String courseCode)
            throws AuthenticationException, CourseNotFoundException, DuplicateRegistrationException, CourseFullException {
        String cleanUsn = usn == null ? "" : usn.trim().toUpperCase();
        Student target = studentById.get(cleanUsn);
        if (target == null) {
            throw new AuthenticationException("Student with USN " + cleanUsn + " not found.");
        }
        return enrollStudent(target, courseCode);
    }

    public synchronized Map<String, Object> dropCourseByUsn(String usn, String courseCode)
            throws AuthenticationException, CourseNotFoundException {
        String cleanUsn = usn == null ? "" : usn.trim().toUpperCase();
        Student target = studentById.get(cleanUsn);
        if (target == null) {
            throw new AuthenticationException("Student with USN " + cleanUsn + " not found.");
        }
        return dropCourse(target, courseCode);
    }

    public synchronized Map<String, Object> deleteEnrollmentRecord(String enrollmentId) throws AuthenticationException {
        String cleanId = enrollmentId == null ? "" : enrollmentId.trim().toUpperCase();
        Enrollment target = null;
        for (Enrollment e : enrollmentRecords) {
            if (cleanId.equalsIgnoreCase(e.getEnrollmentId())) {
                target = e;
                break;
            }
        }
        if (target == null) {
            throw new AuthenticationException("Enrollment record " + cleanId + " not found.");
        }

        if ("ACTIVE".equalsIgnoreCase(target.getStatus())) {
            ArrayList<Student> list = courseWiseStudentLists.get(target.getCourseCode());
            if (list != null) {
                String sid = target.getStudentId();
                boolean removed = list.removeIf(st -> sid.equals(st.getStudentId()));
                if (removed) {
                    Course c = courseCatalog.get(target.getCourseCode());
                    if (c != null) {
                        c.decrementEnrolled();
                    }
                }
            }
        }
        enrollmentRecords.remove(target);
        persistToFirebase();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deletedRecordId", target.getEnrollmentId());
        return out;
    }

    // ==================== ENROLLMENT & CUSTOM EXCEPTIONS ====================

    /**
     * Registers a student for a course.
     * - Checks course existence (throws CourseNotFoundException)
     * - Checks duplicate registration via ArrayList lookup + C Engine (throws DuplicateRegistrationException)
     * - Checks seat availability via Course + C Engine (throws CourseFullException)
     * - Updates HashMap<String, ArrayList<Student>> and ArrayList<Enrollment>
     * - Persists updated records to Firebase
     */
    public synchronized Map<String, Object> enrollStudent(Student student, String courseCode)
            throws CourseNotFoundException, DuplicateRegistrationException, CourseFullException {

        String cleanCode = courseCode == null ? "" : courseCode.trim().toUpperCase();
        Course course = courseCatalog.get(cleanCode);
        if (course == null) {
            throw new CourseNotFoundException(cleanCode);
        }

        ArrayList<Student> enrolledList = courseWiseStudentLists.computeIfAbsent(cleanCode, k -> new ArrayList<>());
        boolean alreadyEnrolled = false;
        for (Student enrolled : enrolledList) {
            if (enrolled.getStudentId().equals(student.getStudentId())) {
                alreadyEnrolled = true;
                break;
            }
        }

        // Cross-verify with compiled C engine
        Map<String, String> cValidation = cEngine.validateEnrollment(
                course.getEnrolledCount(), course.getMaxSeats(), alreadyEnrolled);

        if (alreadyEnrolled || "DUPLICATE".equals(cValidation.get("STATUS"))) {
            throw new DuplicateRegistrationException(student.getStudentId(), cleanCode);
        }

        if (course.isFull() || "FULL".equals(cValidation.get("STATUS"))) {
            throw new CourseFullException(cleanCode, course.getMaxSeats());
        }

        // Perform enrollment
        enrolledList.add(student);
        course.incrementEnrolled();

        Enrollment record = new Enrollment(
                nextEnrollmentId(),
                student.getStudentId(),
                student.getName(),
                student.getEmail(),
                course.getCourseCode(),
                course.getTitle(),
                Instant.now().toString(),
                "ACTIVE"
        );
        enrollmentRecords.add(record);
        persistToFirebase();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enrollment", enrollmentToMap(record));
        result.put("course", courseToMap(course, student.getStudentId()));
        result.put("cEngineValidation", cValidation);
        result.put("firebaseStatus", firebaseClient.getStatus());
        return result;
    }

    public synchronized Map<String, Object> dropCourse(Student student, String courseCode)
            throws CourseNotFoundException, AuthenticationException {
        String cleanCode = courseCode == null ? "" : courseCode.trim().toUpperCase();
        Course course = courseCatalog.get(cleanCode);
        if (course == null) {
            throw new CourseNotFoundException(cleanCode);
        }

        ArrayList<Student> enrolledList = courseWiseStudentLists.get(cleanCode);
        if (enrolledList == null) {
            throw new AuthenticationException("You are not currently enrolled in " + cleanCode + ".");
        }

        boolean removed = enrolledList.removeIf(s -> s.getStudentId().equals(student.getStudentId()));
        if (!removed) {
            throw new AuthenticationException("You are not currently enrolled in " + cleanCode + ".");
        }

        course.decrementEnrolled();

        // Mark active enrollment record as DROPPED while keeping full history
        for (int i = enrollmentRecords.size() - 1; i >= 0; i--) {
            Enrollment e = enrollmentRecords.get(i);
            if (e.getStudentId().equals(student.getStudentId())
                    && e.getCourseCode().equals(cleanCode)
                    && "ACTIVE".equalsIgnoreCase(e.getStatus())) {
                e.setStatus("DROPPED");
                break;
            }
        }

        persistToFirebase();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("droppedCourse", cleanCode);
        result.put("course", courseToMap(course, student.getStudentId()));
        result.put("firebaseStatus", firebaseClient.getStatus());
        return result;
    }

    // ==================== RECORDS & COURSE-WISE STUDENT LISTS ====================

    public synchronized ArrayList<Map<String, Object>> getEnrollmentRecords(String filterStudentId) {
        ArrayList<Map<String, Object>> list = new ArrayList<>();
        // Newest first
        for (int i = enrollmentRecords.size() - 1; i >= 0; i--) {
            Enrollment e = enrollmentRecords.get(i);
            if (filterStudentId == null || filterStudentId.isEmpty() || e.getStudentId().equals(filterStudentId)) {
                list.add(enrollmentToMap(e));
            }
        }
        return list;
    }

    public synchronized Map<String, Object> getCourseWiseStudentList(String courseCode) throws CourseNotFoundException {
        String cleanCode = courseCode == null ? "" : courseCode.trim().toUpperCase();
        Course course = courseCatalog.get(cleanCode);
        if (course == null) {
            throw new CourseNotFoundException(cleanCode);
        }

        ArrayList<Student> students = courseWiseStudentLists.getOrDefault(cleanCode, new ArrayList<>());
        HashMap<String, String> enrolledAtByStudentId = new HashMap<>();
        for (Enrollment e : enrollmentRecords) {
            if (e.getCourseCode().equals(cleanCode) && "ACTIVE".equalsIgnoreCase(e.getStatus())) {
                enrolledAtByStudentId.put(e.getStudentId(), e.getEnrolledAt());
            }
        }

        ArrayList<Map<String, Object>> studentMaps = new ArrayList<>();
        for (Student s : students) {
            Map<String, Object> sm = studentToMap(s);
            sm.put("enrolledAt", enrolledAtByStudentId.getOrDefault(s.getStudentId(), ""));
            studentMaps.add(sm);
        }

        // Generate formatted report via C engine
        String cFormattedRoster = cEngine.generateCourseRosterReport(course, students, enrolledAtByStudentId);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("course", courseToMap(course, null));
        response.put("students", studentMaps);
        response.put("studentCount", students.size());
        response.put("cRosterReport", cFormattedRoster);
        return response;
    }

    public synchronized Map<String, Object> getSystemAudit() {
        ArrayList<Course> allCourses = new ArrayList<>(courseCatalog.values());
        Map<String, String> cAudit = cEngine.runCapacityAudit(allCourses);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("cEngineAvailable", cEngine.isAvailable());
        resp.put("cAudit", cAudit);
        resp.put("totalStudents", studentById.size());
        resp.put("totalRecords", enrollmentRecords.size());
        resp.put("firebase", firebaseClient.getStatus());
        return resp;
    }

    public synchronized Map<String, Object> configureFirebase(String databaseUrl, String authSecret) {
        firebaseClient.configure(databaseUrl, authSecret);
        // Push current dataset to Firebase or sync with existing remote data
        Map<String, Object> remote = firebaseClient.loadSnapshot();
        if (remote != null && remote.containsKey("courses") && remote.containsKey("students")
                && !firebaseClient.isRemoteEmptyOnLastRead()) {
            courseCatalog.clear();
            studentByEmail.clear();
            studentById.clear();
            courseWiseStudentLists.clear();
            enrollmentRecords.clear();
            hydrateFromSnapshot(remote);
        } else {
            persistToFirebase();
        }
        return firebaseClient.getStatus();
    }

    public FirebaseClient getFirebaseClient() {
        return firebaseClient;
    }

    // ==================== SERIALIZATION & PERSISTENCE ====================

    private void persistToFirebase() {
        Map<String, Object> snapshot = new LinkedHashMap<>();

        Map<String, Object> studentsMap = new LinkedHashMap<>();
        for (Student s : studentById.values()) {
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("studentId", s.getStudentId());
            sm.put("name", s.getName());
            sm.put("email", s.getEmail());
            sm.put("department", s.getDepartment());
            sm.put("role", s.getRole());
            sm.put("passwordHash", s.getPasswordHash());
            sm.put("createdAt", s.getCreatedAt());
            studentsMap.put(s.getStudentId(), sm);
        }

        Map<String, Object> coursesMap = new LinkedHashMap<>();
        for (Course c : courseCatalog.values()) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("courseCode", c.getCourseCode());
            cm.put("title", c.getTitle());
            cm.put("instructor", c.getInstructor());
            cm.put("department", c.getDepartment());
            cm.put("schedule", c.getSchedule());
            cm.put("credits", c.getCredits());
            cm.put("maxSeats", c.getMaxSeats());
            cm.put("enrolledCount", c.getEnrolledCount());
            coursesMap.put(c.getCourseCode(), cm);
        }

        ArrayList<Map<String, Object>> enrollmentsList = new ArrayList<>();
        for (Enrollment e : enrollmentRecords) {
            enrollmentsList.add(enrollmentToMap(e));
        }

        // Also store course-wise student lists explicitly in Firebase
        Map<String, Object> rostersMap = new LinkedHashMap<>();
        for (Map.Entry<String, ArrayList<Student>> entry : courseWiseStudentLists.entrySet()) {
            ArrayList<String> ids = new ArrayList<>();
            for (Student st : entry.getValue()) {
                ids.add(st.getStudentId() + " - " + st.getName());
            }
            rostersMap.put(entry.getKey(), ids);
        }

        snapshot.put("students", studentsMap);
        snapshot.put("courses", coursesMap);
        snapshot.put("enrollments", enrollmentsList);
        snapshot.put("courseWiseRosters", rostersMap);
        snapshot.put("updatedAt", Instant.now().toString());

        firebaseClient.saveSnapshot(snapshot);
    }

    private Map<String, Object> studentToMap(Student s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", s.getStudentId());
        m.put("usn", s.getStudentId());
        m.put("name", s.getName());
        m.put("email", s.getEmail());
        m.put("department", s.getDepartment());
        m.put("role", s.getRole());
        m.put("createdAt", s.getCreatedAt());
        return m;
    }

    private Map<String, Object> courseToMap(Course c, String currentStudentId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("courseCode", c.getCourseCode());
        m.put("title", c.getTitle());
        m.put("instructor", c.getInstructor());
        m.put("department", c.getDepartment());
        m.put("schedule", c.getSchedule());
        m.put("credits", c.getCredits());
        m.put("maxSeats", c.getMaxSeats());
        m.put("enrolledCount", c.getEnrolledCount());
        m.put("availableSeats", c.getAvailableSeats());
        m.put("isFull", c.isFull());

        boolean isEnrolled = false;
        if (currentStudentId != null) {
            ArrayList<Student> list = courseWiseStudentLists.get(c.getCourseCode());
            if (list != null) {
                for (Student st : list) {
                    if (st.getStudentId().equals(currentStudentId)) {
                        isEnrolled = true;
                        break;
                    }
                }
            }
        }
        m.put("isEnrolled", isEnrolled);
        return m;
    }

    private Map<String, Object> enrollmentToMap(Enrollment e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enrollmentId", e.getEnrollmentId());
        m.put("studentId", e.getStudentId());
        m.put("studentName", e.getStudentName());
        m.put("studentEmail", e.getStudentEmail());
        m.put("courseCode", e.getCourseCode());
        m.put("courseTitle", e.getCourseTitle());
        m.put("enrolledAt", e.getEnrolledAt());
        m.put("status", e.getStatus());
        return m;
    }
}
