# Gopalan College of Engineering and Management — Course Registration & Enrollment Portal

A responsive **Course Registration & Enrollment Web Portal** built for **Gopalan College of Engineering and Management (GCEM)**, powered by **Java** (OOP, `ArrayList`, `HashMap`, custom exceptions, built-in `HttpServer`), a compiled **Native C Engine**, and **Cloud Firestore** (Free Spark Tier) with automatic local JSON fallback.

**Developed by:** Samiulla (3rd Sem, CSE) & V Brijesh

---

## Quick Start

### Option 1: One-Click Windows Launcher
Double-click **[Start-EduEnroll.bat](Start-EduEnroll.bat)**. It compiles the C engine and Java backend, starts the server, and opens **http://localhost:8080** in your default browser.

### Option 2: PowerShell
```powershell
.\build-and-run.ps1
```
Optional flags:
- `-Port 8081` — Run on a custom port
- `-NoBrowser` — Start without auto-opening the browser

---

## Roles & Capabilities

- **Administrator (`1GD25CS126`):**
  - Full **Courses** CRUD (create, update, and delete courses).
  - Full **Students** CRUD (create student accounts with `1GD` USNs and login passwords, edit student details, reset student passwords, or delete students).
  - Full **Rosters & Records** control (enroll or remove students in courses, delete enrollment records, export CSV rosters).
  - Manage **Cloud Database Settings** (live **Cloud Firestore** free Spark tier in project `gcem-course-portal-1gd`, `asia-south1`).
- **Students (USN login):**
  - View available courses, enroll or drop courses, and view strictly their own registered courses and personal account details.

---

## Live Free Cloud Database

- **Provider:** Google Cloud Firestore (Free Spark Tier)
- **Project:** `gcem-course-portal-1gd` (`asia-south1`)
- **Document:** `gcem_portal/snapshot`
- **Local Mirror:** `data/firebase-local-store.json` (automatically kept in sync)
