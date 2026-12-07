package com.enroll.model;

/**
 * Represents a single enrollment record binding a Student to a Course.
 */
public class Enrollment {
    private String enrollmentId;
    private String studentId;
    private String studentName;
    private String studentEmail;
    private String courseCode;
    private String courseTitle;
    private String enrolledAt;
    private String status; // "ACTIVE" or "DROPPED"

    public Enrollment(String enrollmentId, String studentId, String studentName, String studentEmail,
                      String courseCode, String courseTitle, String enrolledAt, String status) {
        this.enrollmentId = enrollmentId;
        this.studentId = studentId;
        this.studentName = studentName;
        this.studentEmail = studentEmail;
        this.courseCode = courseCode;
        this.courseTitle = courseTitle;
        this.enrolledAt = enrolledAt;
        this.status = status;
    }

    public String getEnrollmentId() { return enrollmentId; }
    public String getStudentId() { return studentId; }
    public String getStudentName() { return studentName; }
    public String getStudentEmail() { return studentEmail; }
    public String getCourseCode() { return courseCode; }
    public String getCourseTitle() { return courseTitle; }
    public String getEnrolledAt() { return enrolledAt; }
    public String getStatus() { return status; }

    public void setStatus(String status) { this.status = status; }
    public void setStudentName(String studentName) { this.studentName = studentName; }
    public void setStudentEmail(String studentEmail) { this.studentEmail = studentEmail; }
    public void setCourseTitle(String courseTitle) { this.courseTitle = courseTitle; }
}
