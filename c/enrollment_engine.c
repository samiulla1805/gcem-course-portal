#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>

#define MAX_STUDENTS 256
#define MAX_COURSES  128
#define SALT_PREFIX  "EDU_ENROLL_2026::"

typedef struct {
    char id[32];
    char name[96];
    char email[96];
    char enrolled_at[40];
} StudentEntry;

typedef struct {
    char code[24];
    int enrolled;
    int capacity;
} CourseStat;

/* 64-bit FNV-1a salted hash with extra mixing rounds for login passwords */
static uint64_t compute_password_hash(const char *password) {
    uint64_t hash = 14695981039346656037ULL;
    const char *salt = SALT_PREFIX;

    while (*salt) {
        hash ^= (uint8_t)(*salt++);
        hash *= 1099511628211ULL;
    }
    while (*password) {
        hash ^= (uint8_t)(*password++);
        hash *= 1099511628211ULL;
    }
    /* Extra avalanche mixing */
    hash ^= hash >> 33;
    hash *= 0xff51afd7ed558ccdULL;
    hash ^= hash >> 33;
    hash *= 0xc4ceb9fe1a85ec53ULL;
    hash ^= hash >> 33;
    return hash;
}

static int cmd_hash(int argc, char *argv[]) {
    if (argc < 3) {
        fprintf(stderr, "Usage: enrollment_engine hash <password>\n");
        return 1;
    }
    uint64_t h1 = compute_password_hash(argv[2]);
    char reversed[256];
    size_t len = strlen(argv[2]);
    if (len >= sizeof(reversed)) len = sizeof(reversed) - 1;
    for (size_t i = 0; i < len; i++) {
        reversed[i] = argv[2][len - 1 - i];
    }
    reversed[len] = '\0';
    uint64_t h2 = compute_password_hash(reversed);

    printf("%08x%08x%08x%08x\n",
           (unsigned int)(h1 >> 32), (unsigned int)(h1 & 0xFFFFFFFFU),
           (unsigned int)(h2 >> 32), (unsigned int)(h2 & 0xFFFFFFFFU));
    return 0;
}

/*
 * Validates seat availability & duplicate registration in C.
 * Args: validate <current_enrolled> <max_seats> <duplicate_flag_0_or_1>
 */
static int cmd_validate(int argc, char *argv[]) {
    if (argc < 5) {
        fprintf(stderr, "Usage: enrollment_engine validate <enrolled> <max_seats> <is_duplicate>\n");
        return 1;
    }
    int enrolled = atoi(argv[2]);
    int max_seats = atoi(argv[3]);
    int is_duplicate = atoi(argv[4]);

    if (max_seats <= 0 || enrolled < 0) {
        printf("STATUS=INVALID|REMAINING=0|UTILIZATION=0.0|MESSAGE=Invalid seat configuration\n");
        return 2;
    }
    if (is_duplicate != 0) {
        int remaining = max_seats - enrolled;
        if (remaining < 0) remaining = 0;
        double pct = ((double)enrolled / (double)max_seats) * 100.0;
        printf("STATUS=DUPLICATE|REMAINING=%d|UTILIZATION=%.1f|MESSAGE=Duplicate enrollment detected by C engine\n",
               remaining, pct);
        return 3;
    }
    if (enrolled >= max_seats) {
        printf("STATUS=FULL|REMAINING=0|UTILIZATION=100.0|MESSAGE=No seats available in course\n");
        return 4;
    }

    int after_enroll = enrolled + 1;
    int remaining = max_seats - after_enroll;
    double pct = ((double)after_enroll / (double)max_seats) * 100.0;
    printf("STATUS=OK|REMAINING=%d|UTILIZATION=%.1f|MESSAGE=Seat confirmed by C validation engine\n",
           remaining, pct);
    return 0;
}

/*
 * Generates a formatted course-wise student list report.
 * Args: roster <course_code> <course_title> <max_seats> [id|name|email|timestamp ...]
 */
static int cmd_roster(int argc, char *argv[]) {
    if (argc < 5) {
        fprintf(stderr, "Usage: enrollment_engine roster <code> <title> <max_seats> [id|name|email|time ...]\n");
        return 1;
    }

    const char *code = argv[2];
    const char *title = argv[3];
    int max_seats = atoi(argv[4]);

    StudentEntry students[MAX_STUDENTS];
    int count = 0;

    for (int i = 5; i < argc && count < MAX_STUDENTS; i++) {
        char buf[320];
        strncpy(buf, argv[i], sizeof(buf) - 1);
        buf[sizeof(buf) - 1] = '\0';

        char *p1 = strchr(buf, '|');
        char *p2 = p1 ? strchr(p1 + 1, '|') : NULL;
        char *p3 = p2 ? strchr(p2 + 1, '|') : NULL;

        if (p1 && p2 && p3) {
            *p1 = '\0';
            *p2 = '\0';
            *p3 = '\0';
            strncpy(students[count].id, buf, sizeof(students[count].id) - 1);
            strncpy(students[count].name, p1 + 1, sizeof(students[count].name) - 1);
            strncpy(students[count].email, p2 + 1, sizeof(students[count].email) - 1);
            strncpy(students[count].enrolled_at, p3 + 1, sizeof(students[count].enrolled_at) - 1);
            students[count].id[sizeof(students[count].id) - 1] = '\0';
            students[count].name[sizeof(students[count].name) - 1] = '\0';
            students[count].email[sizeof(students[count].email) - 1] = '\0';
            students[count].enrolled_at[sizeof(students[count].enrolled_at) - 1] = '\0';
            count++;
        }
    }

    int seats_left = max_seats - count;
    if (seats_left < 0) seats_left = 0;
    double fill_rate = (max_seats > 0) ? ((double)count / (double)max_seats) * 100.0 : 0.0;

    printf("============================================================\n");
    printf(" COURSE-WISE STUDENT ROSTER (Generated by C Engine)\n");
    printf("============================================================\n");
    printf(" Course    : %s - %s\n", code, title);
    printf(" Occupancy : %d / %d seats (%.1f%% full, %d remaining)\n",
           count, max_seats, fill_rate, seats_left);
    printf("------------------------------------------------------------\n");
    printf(" %-4s %-12s %-20s %-20s\n", "#", "USN", "Name", "Email");
    printf("------------------------------------------------------------\n");

    if (count == 0) {
        printf(" (No students currently enrolled in this course)\n");
    } else {
        for (int i = 0; i < count; i++) {
            printf(" %-4d %-12.12s %-20.20s %-20.20s\n",
                   i + 1, students[i].id, students[i].name, students[i].email);
        }
    }
    printf("============================================================\n");
    return 0;
}

/*
 * Computes system-wide enrollment capacity audit across courses.
 * Args: audit [code:enrolled:capacity ...]
 */
static int cmd_audit(int argc, char *argv[]) {
    CourseStat stats[MAX_COURSES];
    int count = 0;
    int total_enrolled = 0;
    int total_capacity = 0;
    int full_courses = 0;

    for (int i = 2; i < argc && count < MAX_COURSES; i++) {
        char buf[128];
        strncpy(buf, argv[i], sizeof(buf) - 1);
        buf[sizeof(buf) - 1] = '\0';

        char *c1 = strchr(buf, ':');
        char *c2 = c1 ? strchr(c1 + 1, ':') : NULL;
        if (c1 && c2) {
            *c1 = '\0';
            *c2 = '\0';
            strncpy(stats[count].code, buf, sizeof(stats[count].code) - 1);
            stats[count].code[sizeof(stats[count].code) - 1] = '\0';
            stats[count].enrolled = atoi(c1 + 1);
            stats[count].capacity = atoi(c2 + 1);

            total_enrolled += stats[count].enrolled;
            total_capacity += stats[count].capacity;
            if (stats[count].enrolled >= stats[count].capacity && stats[count].capacity > 0) {
                full_courses++;
            }
            count++;
        }
    }

    double overall_pct = (total_capacity > 0)
        ? ((double)total_enrolled / (double)total_capacity) * 100.0
        : 0.0;
    int open_seats = total_capacity - total_enrolled;
    if (open_seats < 0) open_seats = 0;

    printf("COURSES=%d|TOTAL_ENROLLED=%d|TOTAL_CAPACITY=%d|OPEN_SEATS=%d|FULL_COURSES=%d|OCCUPANCY=%.1f\n",
           count, total_enrolled, total_capacity, open_seats, full_courses, overall_pct);
    return 0;
}

int main(int argc, char *argv[]) {
    if (argc < 2) {
        printf("Enrollment Native C Engine v1.0\n");
        printf("Commands:\n");
        printf("  hash <password>\n");
        printf("  validate <enrolled> <max_seats> <is_duplicate>\n");
        printf("  roster <code> <title> <max_seats> [id|name|email|time ...]\n");
        printf("  audit [code:enrolled:capacity ...]\n");
        return 0;
    }

    if (strcmp(argv[1], "hash") == 0) {
        return cmd_hash(argc, argv);
    } else if (strcmp(argv[1], "validate") == 0) {
        return cmd_validate(argc, argv);
    } else if (strcmp(argv[1], "roster") == 0) {
        return cmd_roster(argc, argv);
    } else if (strcmp(argv[1], "audit") == 0) {
        return cmd_audit(argc, argv);
    }

    fprintf(stderr, "Unknown command: %s\n", argv[1]);
    return 1;
}
