package com.enroll.exception;

/**
 * Custom exception thrown when a requested course code does not exist in the catalog.
 */
public class CourseNotFoundException extends Exception {
    private static final long serialVersionUID = 1L;
    private final String courseCode;

    public CourseNotFoundException(String courseCode) {
        super("Course not found in catalog: " + courseCode);
        this.courseCode = courseCode;
    }

    public String getCourseCode() { return courseCode; }
}
