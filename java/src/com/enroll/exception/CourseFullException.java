package com.enroll.exception;

/**
 * Custom exception thrown when a student attempts to register for a course
 * that has no remaining seats available.
 */
public class CourseFullException extends Exception {
    private static final long serialVersionUID = 1L;
    private final String courseCode;
    private final int maxSeats;

    public CourseFullException(String courseCode, int maxSeats) {
        super("Course " + courseCode + " is full (" + maxSeats + "/" + maxSeats + " seats taken). No seats available.");
        this.courseCode = courseCode;
        this.maxSeats = maxSeats;
    }

    public String getCourseCode() { return courseCode; }
    public int getMaxSeats() { return maxSeats; }
}
