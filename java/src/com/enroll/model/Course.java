package com.enroll.model;

/**
 * Represents an academic course with seat capacity and enrollment tracking.
 */
public class Course {
    private String courseCode;
    private String title;
    private String instructor;
    private String department;
    private String schedule;
    private int credits;
    private int maxSeats;
    private int enrolledCount;

    public Course(String courseCode, String title, String instructor, String department,
                  String schedule, int credits, int maxSeats, int enrolledCount) {
        this.courseCode = courseCode;
        this.title = title;
        this.instructor = instructor;
        this.department = department;
        this.schedule = schedule;
        this.credits = credits;
        this.maxSeats = maxSeats;
        this.enrolledCount = enrolledCount;
    }

    public String getCourseCode() { return courseCode; }
    public String getTitle() { return title; }
    public String getInstructor() { return instructor; }
    public String getDepartment() { return department; }
    public String getSchedule() { return schedule; }
    public int getCredits() { return credits; }
    public int getMaxSeats() { return maxSeats; }
    public int getEnrolledCount() { return enrolledCount; }

    public int getAvailableSeats() {
        return Math.max(0, maxSeats - enrolledCount);
    }

    public boolean isFull() {
        return enrolledCount >= maxSeats;
    }

    public void incrementEnrolled() {
        this.enrolledCount++;
    }

    public void decrementEnrolled() {
        if (this.enrolledCount > 0) {
            this.enrolledCount--;
        }
    }

    public void setEnrolledCount(int enrolledCount) {
        this.enrolledCount = enrolledCount;
    }

    public void setTitle(String title) { this.title = title; }
    public void setInstructor(String instructor) { this.instructor = instructor; }
    public void setDepartment(String department) { this.department = department; }
    public void setSchedule(String schedule) { this.schedule = schedule; }
    public void setCredits(int credits) { this.credits = credits; }
    public void setMaxSeats(int maxSeats) { this.maxSeats = maxSeats; }
}
