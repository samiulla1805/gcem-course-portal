package com.enroll.exception;

/**
 * Custom exception thrown when a student attempts to register for a course
 * in which they are already enrolled.
 */
public class DuplicateRegistrationException extends Exception {
    private static final long serialVersionUID = 1L;
    private final String studentId;
    private final String courseCode;

    public DuplicateRegistrationException(String studentId, String courseCode) {
        super("Duplicate registration prevented: Student " + studentId + " is already enrolled in " + courseCode + ".");
        this.studentId = studentId;
        this.courseCode = courseCode;
    }

    public String getStudentId() { return studentId; }
    public String getCourseCode() { return courseCode; }
}
