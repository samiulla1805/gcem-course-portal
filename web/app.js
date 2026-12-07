(() => {
  const state = {
    token: localStorage.getItem("eduenroll_token") || "",
    user: null,
    courses: [],
    students: [],
    myStats: null,
    audit: null,
    records: [],
    filter: "ALL",
    department: "ALL",
    search: "",
    studentSearch: "",
    activeTab: "Courses",
    recordsMineOnly: false,
    recordStatusFilter: "ALL",
    currentRoster: null,
    editingCourseCode: null,
    editingStudentUsn: null,
    confirmCallback: null,
    pendingAction: null,
    lastFocusedEl: null,
    toastTimer: null
  };

  const $ = (id) => document.getElementById(id);

  function isAdmin() {
    return Boolean(state.user && String(state.user.role).toUpperCase() === "ADMIN");
  }

  // ==================== TOASTS & HELPERS ====================
  function showToast(title, message, type = "info") {
    const toast = $("toast");
    const icon = $("toastIcon");
    $("toastTitle").textContent = title;
    $("toastMessage").textContent = message;
    toast.className = `toast ${type}`;
    icon.textContent = type === "success" ? "✓" : type === "error" ? "!" : "i";

    clearTimeout(state.toastTimer);
    state.toastTimer = setTimeout(() => {
      toast.classList.add("hidden");
    }, 4500);
  }

  $("toastCloseBtn").addEventListener("click", () => {
    clearTimeout(state.toastTimer);
    $("toast").classList.add("hidden");
  });

  async function api(path, options = {}) {
    const headers = Object.assign({ "Content-Type": "application/json" }, options.headers || {});
    if (state.token) {
      headers["Authorization"] = `Bearer ${state.token}`;
    }
    const res = await fetch(path, {
      method: options.method || "GET",
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined
    });
    const payload = await res.json().catch(() => ({
      success: false,
      exception: "NetworkError",
      error: "Unexpected server response."
    }));
    if (!res.ok || !payload.success) {
      const err = new Error(payload.error || "Request failed");
      err.exception = payload.exception || "Error";
      err.status = res.status;
      throw err;
    }
    return payload.data;
  }

  function escapeHtml(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  function getInitials(name) {
    if (!name) return "ST";
    return name.trim().split(/\s+/).slice(0, 2).map((w) => w[0].toUpperCase()).join("");
  }

  function formatDate(iso) {
    if (!iso) return "";
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return iso;
    return d.toLocaleString(undefined, {
      month: "short",
      day: "numeric",
      hour: "2-digit",
      minute: "2-digit"
    });
  }

  function isCompactView() {
    return window.innerWidth <= 768;
  }

  function setButtonLoading(btn, isLoading, loadingText) {
    if (!btn) return;
    if (isLoading) {
      btn.dataset.originalText = btn.textContent;
      btn.textContent = loadingText;
      btn.disabled = true;
    } else {
      btn.textContent = btn.dataset.originalText || btn.textContent;
      btn.disabled = false;
    }
  }

  // ==================== MODAL MANAGEMENT ====================
  const modals = ["authModal", "studentModal", "courseModal", "firebaseModal", "confirmModal"];

  function openModal(modalId, focusSelector) {
    state.lastFocusedEl = document.activeElement;
    const modal = $(modalId);
    modal.classList.remove("hidden");
    const target = focusSelector ? modal.querySelector(focusSelector) : modal.querySelector("input, select, button");
    if (target) {
      setTimeout(() => target.focus(), 20);
    }
  }

  function closeModal(modalId) {
    const modal = $(modalId);
    if (!modal || modal.classList.contains("hidden")) return;
    modal.classList.add("hidden");
    if (state.lastFocusedEl && typeof state.lastFocusedEl.focus === "function") {
      state.lastFocusedEl.focus();
      state.lastFocusedEl = null;
    }
  }

  modals.forEach((id) => {
    const backdrop = $(id);
    backdrop.addEventListener("click", (e) => {
      if (e.target === backdrop) {
        if (id === "authModal") state.pendingAction = null;
        if (id === "confirmModal") state.confirmCallback = null;
        closeModal(id);
      }
    });
  });

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      modals.forEach((id) => {
        if (!$(id).classList.contains("hidden")) {
          if (id === "authModal") state.pendingAction = null;
          if (id === "confirmModal") state.confirmCallback = null;
          closeModal(id);
        }
      });
    }
  });

  document.querySelectorAll(".toggle-pw-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const input = $(btn.dataset.target);
      if (!input) return;
      const showing = input.type === "text";
      input.type = showing ? "password" : "text";
      btn.textContent = showing ? "Show" : "Hide";
      btn.setAttribute("aria-pressed", String(!showing));
      btn.setAttribute("aria-label", showing ? "Show password" : "Hide password");
    });
  });

  window.addEventListener("resize", () => {
    if (state.activeTab === "Records") renderRecords();
    if (state.activeTab === "Students" && isAdmin()) renderStudents();
    if (state.activeTab === "Rosters" && isAdmin() && state.currentRoster) renderRosterStudents(state.currentRoster);
  });

  // Confirm Dialog Helper
  function openConfirmDialog(title, message, proceedLabel, onConfirm) {
    $("confirmModalTitle").textContent = title;
    $("confirmModalMsg").textContent = message;
    $("confirmProceedBtn").textContent = proceedLabel || "Delete";
    state.confirmCallback = onConfirm;
    openModal("confirmModal", "#confirmCancelBtn");
  }

  $("closeConfirmModal").addEventListener("click", () => {
    state.confirmCallback = null;
    closeModal("confirmModal");
  });
  $("confirmCancelBtn").addEventListener("click", () => {
    state.confirmCallback = null;
    closeModal("confirmModal");
  });
  $("confirmProceedBtn").addEventListener("click", async () => {
    const cb = state.confirmCallback;
    state.confirmCallback = null;
    closeModal("confirmModal");
    if (cb) await cb();
  });

  // ==================== AUTH UI & FLOWS ====================
  function showAuthModal(contextMessage = "Sign in with your USN or email.") {
    $("authPromptContext").textContent = contextMessage;
    $("authInlineError").classList.add("hidden");
    openModal("authModal", "#loginIdentifier");
  }

  $("headerSignInBtn").addEventListener("click", () => showAuthModal());
  $("bannerSignInBtn").addEventListener("click", () => showAuthModal());
  $("closeAuthModal").addEventListener("click", () => {
    state.pendingAction = null;
    closeModal("authModal");
  });

  async function performLogin(identifier, password) {
    const submitBtn = $("loginSubmitBtn");
    $("authInlineError").classList.add("hidden");
    setButtonLoading(submitBtn, true, "Signing in...");
    try {
      const data = await api("/api/auth/login", {
        method: "POST",
        body: { identifier, password }
      });
      await applyAuthenticatedSession(data.token, data.user);
      showToast("Signed In", `Welcome, ${data.user.name}.`, "success");
    } catch (err) {
      $("authInlineError").textContent = err.message;
      $("authInlineError").classList.remove("hidden");
    } finally {
      setButtonLoading(submitBtn, false);
    }
  }

  $("loginForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const identifier = $("loginIdentifier").value.trim();
    const password = $("loginPassword").value;
    if (!identifier || !password) {
      $("authInlineError").textContent = "Please enter your email or USN and password.";
      $("authInlineError").classList.remove("hidden");
      return;
    }
    await performLogin(identifier, password);
  });

  async function applyAuthenticatedSession(token, user) {
    state.token = token;
    state.user = user;
    state.recordsMineOnly = !isAdmin();
    localStorage.setItem("eduenroll_token", token);
    $("loginForm").reset();
    closeModal("authModal");
    updateAuthUI();
    await loadCourses();

    const pending = state.pendingAction;
    state.pendingAction = null;
    if (pending) {
      if (pending.type === "enroll") {
        await enrollInCourse(pending.courseCode);
      } else if (pending.type === "tab") {
        switchTab(pending.tabName);
      }
    } else if (state.activeTab !== "Courses") {
      switchTab(state.activeTab);
    }
  }

  async function signOut() {
    try {
      if (state.token) {
        await api("/api/auth/logout", { method: "POST" });
      }
    } catch (_) {}
    clearSession();
    showToast("Signed Out", "Your session has ended.", "info");
    await loadCourses();
  }

  function clearSession() {
    state.token = "";
    state.user = null;
    state.students = [];
    state.myStats = null;
    state.audit = null;
    state.records = [];
    state.currentRoster = null;
    localStorage.removeItem("eduenroll_token");
    if (state.filter === "ENROLLED") {
      state.filter = "ALL";
      syncFilterChips();
    }
    updateAuthUI();
    if (state.activeTab !== "Courses") {
      switchTab("Courses");
    }
  }

  $("logoutBtn").addEventListener("click", signOut);
  $("headerLogoutBtn").addEventListener("click", signOut);
  $("headerProfileBtn").addEventListener("click", () => switchTab("Profile"));
  $("brandHomeLink").addEventListener("click", (e) => {
    e.preventDefault();
    switchTab("Courses");
  });

  function updateAuthUI() {
    const u = state.user;
    const isAuthed = Boolean(u);
    const admin = isAdmin();
    const student = isAuthed && !admin;

    $("guestBanner").classList.toggle("hidden", isAuthed);
    $("headerSignInBtn").classList.toggle("hidden", isAuthed);
    $("headerUserMenu").classList.toggle("hidden", !isAuthed);
    $("desktopNav").classList.toggle("hidden", !isAuthed);
    $("bottomNav").classList.toggle("hidden", !isAuthed);

    // Role-specific element visibility
    document.querySelectorAll(".admin-only").forEach((el) => {
      el.classList.toggle("hidden", !admin);
    });
    document.querySelectorAll(".student-only").forEach((el) => {
      el.classList.toggle("hidden", !student);
    });

    $("adminActionGroup").classList.toggle("hidden", !admin);
    $("recScopeControl").classList.toggle("hidden", !admin);

    if (isAuthed) {
      const usn = u.usn || u.studentId;
      const initials = getInitials(u.name);
      $("headerAvatar").textContent = initials;
      $("headerGreeting").textContent = u.name;
      $("headerSub").textContent = `${usn} • ${u.role}`;

      $("profileAvatar").textContent = initials;
      $("profileName").textContent = u.name;
      $("profileEmail").textContent = u.email;
      $("profileId").textContent = usn;
      $("profileRole").textContent = u.role;
      $("profileDept").textContent = u.department;

      // Clean student-only vs admin labels
      $("topNavRecordsBtn").textContent = admin ? "Records" : "My Registrations";
      $("botNavRecordsLabel").textContent = admin ? "Records" : "My Courses";
      $("topNavProfileBtn").textContent = admin ? "Settings" : "Account";
      $("botNavProfileLabel").textContent = admin ? "Settings" : "Account";
      $("recordsHeading").textContent = admin ? "Enrollment Records" : "My Registered Courses";
      $("recordsSubtitle").textContent = admin
        ? "Manage all student course registrations and drops"
        : "Courses you have registered for";
      $("profileHeading").textContent = admin ? "Account & Settings" : "My Account";
      $("profileSubtitle").textContent = admin
        ? "Manage administrator profile and cloud database connection"
        : "Your personal GCEM student details";

      if (admin) {
        state.recordsMineOnly = false;
        $("recAllBtn").classList.add("active");
        $("recAllBtn").setAttribute("aria-pressed", "true");
        $("recMineBtn").classList.remove("active");
        $("recMineBtn").setAttribute("aria-pressed", "false");
      } else {
        state.recordsMineOnly = true;
      }
    }
  }

  // ==================== NAVIGATION TABS ====================
  function bindTabButtons(selector) {
    document.querySelectorAll(selector).forEach((btn) => {
      btn.addEventListener("click", () => {
        const tab = btn.dataset.tab;
        if (!state.user) {
          state.pendingAction = { type: "tab", tabName: tab };
          showAuthModal("Sign in to access your portal.");
          return;
        }
        if ((tab === "Students" || tab === "Rosters") && !isAdmin()) {
          return;
        }
        switchTab(tab);
      });
    });
  }

  bindTabButtons(".top-nav-item");
  bindTabButtons(".nav-item");

  function switchTab(tabName) {
    if ((tabName === "Students" || tabName === "Rosters") && !isAdmin()) {
      tabName = "Courses";
    }
    state.activeTab = tabName;
    document.querySelectorAll(".top-nav-item, .nav-item").forEach((b) => {
      const isMatch = b.dataset.tab === tabName;
      b.classList.toggle("active", isMatch);
      b.setAttribute("aria-selected", String(isMatch));
    });
    document.querySelectorAll(".tab-view").forEach((v) => {
      v.classList.remove("active");
    });
    $(`view${tabName}`).classList.add("active");

    if (tabName === "Courses") loadCourses();
    if (tabName === "Students" && isAdmin()) loadStudents();
    if (tabName === "Records" && state.user) loadRecords();
    if (tabName === "Rosters" && isAdmin()) loadRosterTab();
    if (tabName === "Profile" && isAdmin()) loadSystemAudit();
  }

  // ==================== COURSES & ENROLLMENT ====================
  $("courseSearch").addEventListener("input", (e) => {
    state.search = e.target.value.trim().toLowerCase();
    $("clearSearchBtn").classList.toggle("hidden", state.search.length === 0);
    renderCourses();
  });

  $("clearSearchBtn").addEventListener("click", () => {
    $("courseSearch").value = "";
    state.search = "";
    $("clearSearchBtn").classList.add("hidden");
    renderCourses();
    $("courseSearch").focus();
  });

  function syncFilterChips() {
    document.querySelectorAll("#statusFilters .chip").forEach((chip) => {
      const active = chip.dataset.filter === state.filter;
      chip.classList.toggle("active", active);
      chip.setAttribute("aria-pressed", String(active));
    });
  }

  document.querySelectorAll("#statusFilters .chip").forEach((chip) => {
    chip.addEventListener("click", () => {
      state.filter = chip.dataset.filter;
      syncFilterChips();
      renderCourses();
    });
  });

  $("deptSelect").addEventListener("change", (e) => {
    state.department = e.target.value;
    renderCourses();
  });

  async function loadCourses() {
    try {
      const data = await api("/api/courses");
      state.courses = data.courses || [];
      state.myStats = data.myStats || null;
      state.audit = isAdmin() ? (data.audit || null) : null;

      if (isAdmin()) {
        updateAuditUI(state.audit);
        populateRosterDropdown();
      }
      updateDashboardStats();
      populateDepartmentFilter();
      renderCourses();
    } catch (err) {
      if (err.status === 401) {
        clearSession();
      } else {
        showToast("Load Error", err.message, "error");
      }
    }
  }

  function populateDepartmentFilter() {
    const sel = $("deptSelect");
    const prev = state.department;
    const depts = Array.from(new Set(state.courses.map((c) => c.department).filter(Boolean))).sort();
    sel.innerHTML = `<option value="ALL">All Departments</option>` +
      depts.map((d) => `<option value="${escapeHtml(d)}">${escapeHtml(d)}</option>`).join("");
    if (depts.includes(prev)) {
      sel.value = prev;
    } else {
      state.department = "ALL";
      sel.value = "ALL";
    }
  }

  function updateDashboardStats() {
    if (isAdmin() && state.audit) {
      const cAudit = state.audit.cAudit || {};
      $("statOneLabel").textContent = "Catalog Courses";
      $("statOneVal").textContent = state.courses.length;
      $("statOneSub").textContent = `${state.audit.totalStudents ?? 0} registered students`;

      $("statTwoLabel").textContent = "Open Seats";
      $("statTwoVal").textContent = cAudit.OPEN_SEATS ?? "--";
      $("statTwoSub").textContent = cAudit.TOTAL_CAPACITY ? `Of ${cAudit.TOTAL_CAPACITY} total seats` : "Across all courses";

      $("statThreeLabel").textContent = "Total Enrolled";
      $("statThreeVal").textContent = cAudit.TOTAL_ENROLLED ?? "--";
      $("statThreeSub").textContent = `Occupancy: ${cAudit.OCCUPANCY ?? "0"}%`;
      return;
    }

    if (state.user && state.myStats) {
      $("statOneLabel").textContent = "My Registered";
      $("statOneVal").textContent = state.myStats.enrolledCourses;
      $("statOneSub").textContent = "Active course registrations";

      $("statTwoLabel").textContent = "My Credits";
      $("statTwoVal").textContent = state.myStats.enrolledCredits;
      $("statTwoSub").textContent = "Total registered credits";

      $("statThreeLabel").textContent = "Available Courses";
      $("statThreeVal").textContent = state.myStats.availableCourses ?? state.courses.filter((c) => !c.isFull).length;
      $("statThreeSub").textContent = "Open for enrollment";
      return;
    }

    // Guest summary
    const openCourses = state.courses.filter((c) => !c.isFull).length;
    const openSeats = state.courses.reduce((sum, c) => sum + (c.availableSeats || 0), 0);
    $("statOneLabel").textContent = "Catalog Courses";
    $("statOneVal").textContent = state.courses.length;
    $("statOneSub").textContent = "GCEM Course Offerings";

    $("statTwoLabel").textContent = "Open Seats";
    $("statTwoVal").textContent = openSeats;
    $("statTwoSub").textContent = "Available seats";

    $("statThreeLabel").textContent = "Available Courses";
    $("statThreeVal").textContent = openCourses;
    $("statThreeSub").textContent = "Open for enrollment";
  }

  function updateAuditUI(audit) {
    if (!audit || !isAdmin()) return;
    const fb = audit.firebase || {};
    const connected = Boolean(fb.cloudConnected);

    $("headerFbDot").classList.toggle("connected", connected);
    $("headerFbText").textContent = connected ? "Cloud Live" : "Local DB";

    const badge = $("profileFbBadge");
    badge.textContent = connected ? "Cloud Live (Free)" : "Local Mode";
    badge.classList.toggle("connected", connected);
    $("profileFbDesc").textContent = fb.lastSyncStatus || "Synced with Cloud Firestore (Free Spark Tier).";

    if (fb.databaseUrl && !$("fbDbUrl").value) {
      $("fbDbUrl").value = fb.databaseUrl;
    }
  }

  function renderCourses() {
    const container = $("courseList");
    const admin = isAdmin();
    const filtered = state.courses.filter((c) => {
      if (state.filter === "OPEN" && c.isFull) return false;
      if (state.filter === "FULL" && !c.isFull) return false;
      if (state.filter === "ENROLLED" && !c.isEnrolled) return false;
      if (state.department !== "ALL" && c.department !== state.department) return false;
      if (state.search) {
        const hay = `${c.courseCode} ${c.title} ${c.instructor} ${c.department} ${c.schedule}`.toLowerCase();
        if (!hay.includes(state.search)) return false;
      }
      return true;
    });

    $("courseCountText").textContent =
      `Showing ${filtered.length} of ${state.courses.length} course${state.courses.length === 1 ? "" : "s"}`;

    if (filtered.length === 0) {
      container.innerHTML = `
        <div class="empty-state">
          <strong>No matching courses</strong>
          Try clearing your search or choosing a different filter.
        </div>`;
      return;
    }

    container.innerHTML = filtered.map((c) => {
      const pct = c.maxSeats > 0 ? Math.min(100, Math.round((c.enrolledCount / c.maxSeats) * 100)) : 0;
      const statusClass = c.isFull ? "full" : c.availableSeats <= 2 ? "low" : "open";
      const seatText = c.isFull
        ? "Full"
        : `${c.availableSeats} seat${c.availableSeats === 1 ? "" : "s"} left`;
      const codeEsc = escapeHtml(c.courseCode);

      let actionButtons = "";
      if (admin) {
        actionButtons = `
          <button class="btn-roster-mini" data-action="roster" data-code="${codeEsc}" type="button">Roster</button>
          <button class="btn-roster-mini" data-action="edit-course" data-code="${codeEsc}" type="button">Edit</button>
          <button class="btn-drop" data-action="delete-course" data-code="${codeEsc}" type="button">Delete</button>
        `;
      } else if (state.user && c.isEnrolled) {
        actionButtons = `
          <span class="btn-enrolled-badge" aria-label="Registered in ${codeEsc}">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" aria-hidden="true">
              <polyline points="20 6 9 17 4 12"/>
            </svg>
            Registered
          </span>
          <button class="btn-drop" data-action="drop" data-code="${codeEsc}" type="button">Drop</button>
        `;
      } else if (c.isFull) {
        actionButtons = `
          <button class="btn-full-status" type="button" disabled aria-disabled="true">Course Full</button>
        `;
      } else {
        const enrollLabel = state.user ? "Enroll" : "Sign in to Enroll";
        actionButtons = `
          <button class="btn-enroll" data-action="enroll" data-code="${codeEsc}" type="button">${enrollLabel}</button>
        `;
      }

      return `
        <article class="course-card">
          <div class="course-top">
            <div class="course-code-group">
              <span class="course-code-pill">${codeEsc}</span>
              <span class="credits-pill">${c.credits} Credits</span>
            </div>
            <span class="seat-badge ${statusClass}">${seatText}</span>
          </div>

          <div>
            <div class="course-dept">${escapeHtml(c.department)}</div>
            <h3 class="course-title">${escapeHtml(c.title)}</h3>
          </div>

          <div class="course-meta">
            <div class="meta-line">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/><circle cx="12" cy="7" r="4"/>
              </svg>
              <span>${escapeHtml(c.instructor)}</span>
            </div>
            <div class="meta-line">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/>
              </svg>
              <span>${escapeHtml(c.schedule)}</span>
            </div>
          </div>

          <div class="seat-progress-wrap">
            <div class="seat-progress-labels">
              <span>Seats Available</span>
              <span>${c.availableSeats} / ${c.maxSeats} open</span>
            </div>
            <div class="seat-bar" role="progressbar" aria-valuenow="${pct}" aria-valuemin="0" aria-valuemax="100" aria-label="${codeEsc} seat occupancy">
              <div class="seat-fill ${statusClass}" style="width:${pct}%"></div>
            </div>
          </div>

          <div class="course-actions">${actionButtons}</div>
        </article>
      `;
    }).join("");

    container.querySelectorAll("button[data-action]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const action = btn.dataset.action;
        const code = btn.dataset.code;
        if (action === "enroll") {
          if (!state.user) {
            state.pendingAction = { type: "enroll", courseCode: code };
            showAuthModal(`Sign in to enroll in ${code}.`);
            return;
          }
          enrollInCourse(code, btn);
        } else if (action === "drop") {
          dropCourse(code, btn);
        } else if (action === "roster" && admin) {
          openCourseRoster(code);
        } else if (action === "edit-course" && admin) {
          openEditCourseModal(code);
        } else if (action === "delete-course" && admin) {
          confirmDeleteCourse(code);
        }
      });
    });
  }

  async function enrollInCourse(courseCode, triggerBtn) {
    setButtonLoading(triggerBtn, true, "Enrolling...");
    try {
      const res = await api("/api/enroll", {
        method: "POST",
        body: { courseCode }
      });
      showToast(
        `Registered in ${courseCode}`,
        `Confirmation ${res.enrollment.enrollmentId} saved.`,
        "success"
      );
      await loadCourses();
    } catch (err) {
      if (err.status === 401) {
        clearSession();
        state.pendingAction = { type: "enroll", courseCode };
        showAuthModal(`Please sign in to enroll in ${courseCode}.`);
      } else {
        showToast("Enrollment Unavailable", err.message, "error");
      }
    } finally {
      setButtonLoading(triggerBtn, false);
    }
  }

  async function dropCourse(courseCode, triggerBtn) {
    setButtonLoading(triggerBtn, true, "Dropping...");
    try {
      await api("/api/drop", {
        method: "POST",
        body: { courseCode }
      });
      showToast("Course Dropped", `Your registration in ${courseCode} was dropped.`, "info");
      await loadCourses();
    } catch (err) {
      if (err.status === 401) {
        clearSession();
        showAuthModal("Session expired. Please sign in again.");
      } else {
        showToast("Unable to Drop Course", err.message, "error");
      }
    } finally {
      setButtonLoading(triggerBtn, false);
    }
  }

  // ==================== ADMIN: STUDENTS MANAGEMENT ====================
  $("studentSearch").addEventListener("input", (e) => {
    state.studentSearch = e.target.value.trim().toLowerCase();
    renderStudents();
  });

  async function loadStudents() {
    if (!isAdmin()) return;
    try {
      const data = await api("/api/students");
      state.students = data.students || [];
      renderStudents();
    } catch (err) {
      showToast("Error Loading Students", err.message, "error");
    }
  }

  function renderStudents() {
    if (!isAdmin()) return;
    const container = $("studentsList");
    const filtered = state.students.filter((s) => {
      if (!state.studentSearch) return true;
      const hay = `${s.usn || s.studentId} ${s.name} ${s.email} ${s.department}`.toLowerCase();
      return hay.includes(state.studentSearch);
    });

    if (filtered.length === 0) {
      container.innerHTML = `
        <div class="empty-state">
          <strong>No students found</strong>
          Add a new student account or clear your search.
        </div>`;
      return;
    }

    if (isCompactView()) {
      container.innerHTML = `<div class="card-stack">${filtered.map((s) => {
        const usn = escapeHtml(s.usn || s.studentId);
        return `
          <div class="record-card">
            <div class="record-top">
              <span class="mono-cell">${usn}</span>
              <span class="credits-pill">${s.enrolledCourses ?? 0} courses</span>
            </div>
            <div class="record-course">${escapeHtml(s.name)}</div>
            <div class="record-meta">
              <span>${escapeHtml(s.department)}</span>
              <span>${escapeHtml(s.email)}</span>
            </div>
            <div class="course-actions">
              <button class="btn-roster-mini" data-stu-action="edit" data-usn="${usn}" type="button">Edit / Password</button>
              <button class="btn-drop" data-stu-action="delete" data-usn="${usn}" type="button">Delete</button>
            </div>
          </div>
        `;
      }).join("")}</div>`;
    } else {
      container.innerHTML = `
        <div class="data-table-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th>USN</th>
                <th>Name</th>
                <th>Branch</th>
                <th>Email</th>
                <th>Courses</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              ${filtered.map((s) => {
                const usn = escapeHtml(s.usn || s.studentId);
                return `
                  <tr>
                    <td class="mono-cell">${usn}</td>
                    <td><strong>${escapeHtml(s.name)}</strong></td>
                    <td>${escapeHtml(s.department)}</td>
                    <td>${escapeHtml(s.email)}</td>
                    <td>${s.enrolledCourses ?? 0} (${s.enrolledCredits ?? 0} CR)</td>
                    <td>
                      <div class="table-actions">
                        <button class="btn-secondary btn-xs" data-stu-action="edit" data-usn="${usn}" type="button">Edit / Password</button>
                        <button class="btn-danger-outline btn-xs" data-stu-action="delete" data-usn="${usn}" type="button">Delete</button>
                      </div>
                    </td>
                  </tr>
                `;
              }).join("")}
            </tbody>
          </table>
        </div>
      `;
    }

    container.querySelectorAll("button[data-stu-action]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const action = btn.dataset.stuAction;
        const usn = btn.dataset.usn;
        if (action === "edit") openEditStudentModal(usn);
        if (action === "delete") confirmDeleteStudent(usn);
      });
    });
  }

  function openAddStudentModal() {
    state.editingStudentUsn = null;
    $("studentModalTitle").textContent = "Add Student Account";
    $("studentModalSub").textContent = "Create a student login account with a GCEM USN and password.";
    $("studentSubmitBtn").textContent = "Create Student Account";
    $("nsPasswordLabel").textContent = "Login Password";
    $("nsPasswordHint").textContent = "Minimum 4 characters";
    $("nsPassword").required = true;
    $("nsUsnSuffix").disabled = false;
    $("studentForm").reset();
    $("studentInlineError").classList.add("hidden");
    openModal("studentModal", "#nsName");
  }

  function openEditStudentModal(usn) {
    const s = state.students.find((item) => (item.usn || item.studentId) === usn);
    if (!s) return;
    state.editingStudentUsn = usn;
    $("studentModalTitle").textContent = `Edit Student (${usn})`;
    $("studentModalSub").textContent = "Update student details or set a new login password.";
    $("studentSubmitBtn").textContent = "Save Changes";
    $("nsPasswordLabel").textContent = "New Login Password (Optional)";
    $("nsPasswordHint").textContent = "Leave blank to keep the existing password";
    $("nsPassword").required = false;
    $("nsName").value = s.name;
    $("nsDept").value = s.department;
    $("nsEmail").value = s.email;
    $("nsPassword").value = "";
    const suffix = usn.startsWith("1GD") ? usn.slice(3) : usn;
    $("nsUsnSuffix").value = suffix;
    $("nsUsnSuffix").disabled = true;
    $("studentInlineError").classList.add("hidden");
    openModal("studentModal", "#nsName");
  }

  $("openAddStudentBtn").addEventListener("click", openAddStudentModal);
  $("studentsTabAddBtn").addEventListener("click", openAddStudentModal);
  $("closeStudentModal").addEventListener("click", () => closeModal("studentModal"));

  $("nsUsnSuffix").addEventListener("input", (e) => {
    let val = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, "");
    if (val.startsWith("1GD")) {
      val = val.slice(3);
    }
    e.target.value = val.slice(0, 7);
  });

  $("studentForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const submitBtn = $("studentSubmitBtn");
    $("studentInlineError").classList.add("hidden");

    const name = $("nsName").value.trim();
    const dept = $("nsDept").value;
    const email = $("nsEmail").value.trim();
    const password = $("nsPassword").value;
    const isEdit = Boolean(state.editingStudentUsn);
    const usn = isEdit ? state.editingStudentUsn : ("1GD" + $("nsUsnSuffix").value.trim().toUpperCase());

    if (name.length < 2) {
      $("studentInlineError").textContent = "Please enter the student's full name (at least 2 characters).";
      $("studentInlineError").classList.remove("hidden");
      return;
    }
    if (!isEdit && !/^1GD\d{2}[A-Z]{2,3}\d{3}$/.test(usn)) {
      $("studentInlineError").textContent = "Enter a valid USN (1GD + 2-digit year + branch code + 3-digit roll number).";
      $("studentInlineError").classList.remove("hidden");
      return;
    }
    if (!email.includes("@") || !email.includes(".")) {
      $("studentInlineError").textContent = "Please enter a valid email address.";
      $("studentInlineError").classList.remove("hidden");
      return;
    }
    if ((!isEdit && password.length < 4) || (isEdit && password.length > 0 && password.length < 4)) {
      $("studentInlineError").textContent = "Password must be at least 4 characters long.";
      $("studentInlineError").classList.remove("hidden");
      return;
    }

    setButtonLoading(submitBtn, true, isEdit ? "Saving..." : "Creating...");
    try {
      if (isEdit) {
        await api(`/api/students/${encodeURIComponent(usn)}`, {
          method: "PUT",
          body: { name, email, department: dept, password }
        });
        showToast("Student Updated", `Updated ${name} (${usn}).`, "success");
      } else {
        const created = await api("/api/students", {
          method: "POST",
          body: { name, usn, department: dept, role: "STUDENT", email, password }
        });
        showToast("Student Created", `Added ${created.user.name} (${created.user.usn}).`, "success");
      }
      closeModal("studentModal");
      $("studentForm").reset();
      await Promise.all([loadCourses(), loadStudents()]);
    } catch (err) {
      $("studentInlineError").textContent = err.message;
      $("studentInlineError").classList.remove("hidden");
    } finally {
      setButtonLoading(submitBtn, false);
    }
  });

  function confirmDeleteStudent(usn) {
    openConfirmDialog(
      "Delete Student",
      `Delete student ${usn} and remove all of their course registrations?`,
      "Delete Student",
      async () => {
        try {
          await api(`/api/students/${encodeURIComponent(usn)}`, { method: "DELETE" });
          showToast("Student Deleted", `Removed ${usn} from the system.`, "info");
          await Promise.all([loadCourses(), loadStudents()]);
        } catch (err) {
          showToast("Delete Failed", err.message, "error");
        }
      }
    );
  }

  // ==================== ADMIN: COURSE CREATE / EDIT / DELETE ====================
  function openAddCourseModal() {
    state.editingCourseCode = null;
    $("courseModalTitle").textContent = "Add New Course";
    $("courseModalSub").textContent = "Publish a new course to the GCEM catalog.";
    $("courseSubmitBtn").textContent = "Create Course";
    $("ncCode").disabled = false;
    $("courseForm").reset();
    $("courseInlineError").classList.add("hidden");
    openModal("courseModal", "#ncCode");
  }

  function openEditCourseModal(courseCode) {
    const c = state.courses.find((item) => item.courseCode === courseCode);
    if (!c) return;
    state.editingCourseCode = courseCode;
    $("courseModalTitle").textContent = `Edit Course (${courseCode})`;
    $("courseModalSub").textContent = "Update course details, instructor, schedule, or seat capacity.";
    $("courseSubmitBtn").textContent = "Save Changes";
    $("ncCode").value = c.courseCode;
    $("ncCode").disabled = true;
    $("ncTitle").value = c.title;
    $("ncInstructor").value = c.instructor;
    $("ncDept").value = c.department;
    $("ncSchedule").value = c.schedule;
    $("ncCredits").value = c.credits;
    $("ncSeats").value = c.maxSeats;
    $("courseInlineError").classList.add("hidden");
    openModal("courseModal", "#ncTitle");
  }

  function confirmDeleteCourse(courseCode) {
    openConfirmDialog(
      "Delete Course",
      `Delete course ${courseCode} and all associated enrollment records?`,
      "Delete Course",
      async () => {
        try {
          await api(`/api/courses/${encodeURIComponent(courseCode)}`, { method: "DELETE" });
          showToast("Course Deleted", `${courseCode} removed from catalog.`, "info");
          await loadCourses();
        } catch (err) {
          showToast("Delete Failed", err.message, "error");
        }
      }
    );
  }

  $("openAddCourseBtn").addEventListener("click", openAddCourseModal);
  $("closeCourseModal").addEventListener("click", () => closeModal("courseModal"));

  $("courseForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const submitBtn = $("courseSubmitBtn");
    $("courseInlineError").classList.add("hidden");

    const isEdit = Boolean(state.editingCourseCode);
    const courseCode = isEdit ? state.editingCourseCode : $("ncCode").value.trim().toUpperCase();
    const body = {
      courseCode,
      title: $("ncTitle").value.trim(),
      instructor: $("ncInstructor").value.trim(),
      department: $("ncDept").value.trim(),
      schedule: $("ncSchedule").value.trim(),
      credits: parseInt($("ncCredits").value, 10) || 4,
      maxSeats: parseInt($("ncSeats").value, 10) || 60
    };

    setButtonLoading(submitBtn, true, isEdit ? "Saving..." : "Creating...");
    try {
      if (isEdit) {
        await api(`/api/courses/${encodeURIComponent(courseCode)}`, { method: "PUT", body });
        showToast("Course Updated", `${courseCode} details updated.`, "success");
      } else {
        const created = await api("/api/courses", { method: "POST", body });
        showToast("Course Published", `${created.courseCode} added to catalog.`, "success");
      }
      closeModal("courseModal");
      $("courseForm").reset();
      await loadCourses();
    } catch (err) {
      $("courseInlineError").textContent = err.message;
      $("courseInlineError").classList.remove("hidden");
    } finally {
      setButtonLoading(submitBtn, false);
    }
  });

  // ==================== RECORDS / MY REGISTRATIONS ====================
  $("recMineBtn").addEventListener("click", () => {
    state.recordsMineOnly = true;
    $("recMineBtn").classList.add("active");
    $("recMineBtn").setAttribute("aria-pressed", "true");
    $("recAllBtn").classList.remove("active");
    $("recAllBtn").setAttribute("aria-pressed", "false");
    loadRecords();
  });

  $("recAllBtn").addEventListener("click", () => {
    state.recordsMineOnly = false;
    $("recAllBtn").classList.add("active");
    $("recAllBtn").setAttribute("aria-pressed", "true");
    $("recMineBtn").classList.remove("active");
    $("recMineBtn").setAttribute("aria-pressed", "false");
    loadRecords();
  });

  document.querySelectorAll("#recordStatusFilters .chip").forEach((chip) => {
    chip.addEventListener("click", () => {
      state.recordStatusFilter = chip.dataset.recStatus;
      document.querySelectorAll("#recordStatusFilters .chip").forEach((c) => {
        const active = c.dataset.recStatus === state.recordStatusFilter;
        c.classList.toggle("active", active);
        c.setAttribute("aria-pressed", String(active));
      });
      renderRecords();
    });
  });

  async function loadRecords() {
    if (!state.user) return;
    try {
      const qs = state.recordsMineOnly ? "?mine=true" : "";
      const data = await api(`/api/enrollments${qs}`);
      state.records = data.records || [];
      renderRecords();
    } catch (err) {
      if (err.status === 401) {
        clearSession();
        showAuthModal("Please sign in to view your registrations.");
      } else {
        showToast("Load Error", err.message, "error");
      }
    }
  }

  function renderRecords() {
    const admin = isAdmin();
    const filtered = state.records.filter((r) => {
      if (state.recordStatusFilter === "ALL") return true;
      return String(r.status).toUpperCase() === state.recordStatusFilter;
    });

    $("recordCountBadge").textContent = `${filtered.length} record${filtered.length === 1 ? "" : "s"}`;
    const container = $("recordsList");

    if (filtered.length === 0) {
      container.innerHTML = `
        <div class="empty-state">
          <strong>No registrations found</strong>
          Enroll in a course from the Courses tab or adjust your filter.
        </div>`;
      return;
    }

    if (isCompactView()) {
      container.innerHTML = `<div class="card-stack">${filtered.map((r) => {
        const isDropped = String(r.status).toUpperCase() === "DROPPED";
        const recId = escapeHtml(r.enrollmentId);
        return `
          <div class="record-card">
            <div class="record-top">
              <span class="mono-cell">${recId}</span>
              <span class="status-badge ${isDropped ? "dropped" : "active"}">${escapeHtml(r.status)}</span>
            </div>
            <div class="record-course">${escapeHtml(r.courseCode)} &mdash; ${escapeHtml(r.courseTitle)}</div>
            <div class="record-meta">
              <span>${admin ? `${escapeHtml(r.studentName)} (${escapeHtml(r.studentId)})` : escapeHtml(r.studentId)}</span>
              <span>${formatDate(r.enrolledAt)}</span>
            </div>
            ${admin ? `<div class="course-actions"><button class="btn-drop" data-del-rec="${recId}" type="button">Delete Record</button></div>` : ""}
          </div>
        `;
      }).join("")}</div>`;
    } else {
      container.innerHTML = `
        <div class="data-table-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th>Record ID</th>
                <th>Course</th>
                ${admin ? "<th>Student</th><th>USN</th>" : ""}
                <th>Date</th>
                <th>Status</th>
                ${admin ? "<th>Action</th>" : ""}
              </tr>
            </thead>
            <tbody>
              ${filtered.map((r) => {
                const isDropped = String(r.status).toUpperCase() === "DROPPED";
                const recId = escapeHtml(r.enrollmentId);
                return `
                  <tr>
                    <td class="mono-cell">${recId}</td>
                    <td><strong>${escapeHtml(r.courseCode)}</strong> &mdash; ${escapeHtml(r.courseTitle)}</td>
                    ${admin ? `<td>${escapeHtml(r.studentName)}</td><td class="mono-cell">${escapeHtml(r.studentId)}</td>` : ""}
                    <td>${formatDate(r.enrolledAt)}</td>
                    <td><span class="status-badge ${isDropped ? "dropped" : "active"}">${escapeHtml(r.status)}</span></td>
                    ${admin ? `<td><button class="btn-danger-outline btn-xs" data-del-rec="${recId}" type="button">Delete</button></td>` : ""}
                  </tr>
                `;
              }).join("")}
            </tbody>
          </table>
        </div>
      `;
    }

    if (admin) {
      container.querySelectorAll("button[data-del-rec]").forEach((btn) => {
        btn.addEventListener("click", () => {
          const recId = btn.dataset.delRec;
          openConfirmDialog(
            "Delete Enrollment Record",
            `Delete record ${recId}? If active, this will also release the student's seat.`,
            "Delete Record",
            async () => {
              try {
                await api(`/api/enrollments/${encodeURIComponent(recId)}`, { method: "DELETE" });
                showToast("Record Deleted", `Removed ${recId}.`, "info");
                await Promise.all([loadRecords(), loadCourses()]);
              } catch (err) {
                showToast("Delete Failed", err.message, "error");
              }
            }
          );
        });
      });
    }
  }

  // ==================== ROSTERS TAB (ADMIN ONLY) ====================
  function populateRosterDropdown(selectedCode) {
    const sel = $("rosterCourseSelect");
    const prev = selectedCode || sel.value;
    sel.innerHTML = state.courses.map((c) =>
      `<option value="${escapeHtml(c.courseCode)}">${escapeHtml(c.courseCode)} — ${escapeHtml(c.title)} (${c.enrolledCount}/${c.maxSeats})</option>`
    ).join("");
    if (prev && state.courses.some((c) => c.courseCode === prev)) {
      sel.value = prev;
    }
  }

  function populateRosterStudentPicker(enrolledStudents) {
    const sel = $("rosterEnrollStudentSelect");
    const enrolledSet = new Set((enrolledStudents || []).map((s) => s.usn || s.studentId));
    const available = state.students.filter((s) => !enrolledSet.has(s.usn || s.studentId));
    if (available.length === 0) {
      sel.innerHTML = `<option value="">All students already enrolled</option>`;
      $("rosterEnrollBtn").disabled = true;
    } else {
      sel.innerHTML = available.map((s) => {
        const usn = escapeHtml(s.usn || s.studentId);
        return `<option value="${usn}">${usn} — ${escapeHtml(s.name)}</option>`;
      }).join("");
      $("rosterEnrollBtn").disabled = false;
    }
  }

  $("rosterCourseSelect").addEventListener("change", () => {
    fetchRoster($("rosterCourseSelect").value);
  });

  $("rosterEnrollBtn").addEventListener("click", async () => {
    const usn = $("rosterEnrollStudentSelect").value;
    const courseCode = $("rosterCourseSelect").value;
    if (!usn || !courseCode) return;
    setButtonLoading($("rosterEnrollBtn"), true, "Adding...");
    try {
      await api("/api/admin/enroll", {
        method: "POST",
        body: { usn, courseCode }
      });
      showToast("Student Enrolled", `Enrolled ${usn} into ${courseCode}.`, "success");
      await Promise.all([fetchRoster(courseCode), loadCourses()]);
    } catch (err) {
      showToast("Enrollment Failed", err.message, "error");
    } finally {
      setButtonLoading($("rosterEnrollBtn"), false);
    }
  });

  function openCourseRoster(courseCode) {
    populateRosterDropdown(courseCode);
    switchTab("Rosters");
  }

  async function loadRosterTab() {
    if (!isAdmin()) return;
    if (state.courses.length === 0) await loadCourses();
    if (state.students.length === 0) await loadStudents();
    populateRosterDropdown();
    const code = $("rosterCourseSelect").value;
    if (code) await fetchRoster(code);
  }

  async function fetchRoster(courseCode) {
    if (!courseCode || !isAdmin()) return;
    try {
      if (state.students.length === 0) await loadStudents();
      const data = await api(`/api/courses/${encodeURIComponent(courseCode)}/students`);
      state.currentRoster = data;
      const c = data.course;
      const students = data.students || [];

      $("rosterSummaryCard").innerHTML = `
        <div>
          <h3>${escapeHtml(c.courseCode)} &mdash; ${escapeHtml(c.title)}</h3>
          <p>${escapeHtml(c.instructor)} &bull; ${escapeHtml(c.schedule)} &bull; ${c.credits} Credits</p>
        </div>
        <div class="mono-badge">${c.enrolledCount} / ${c.maxSeats} Seats Filled</div>
      `;
      $("rosterCountLabel").textContent = `${students.length} enrolled`;
      populateRosterStudentPicker(students);
      renderRosterStudents(data);
    } catch (err) {
      showToast("Roster Error", err.message, "error");
    }
  }

  function renderRosterStudents(data) {
    const c = data.course;
    const students = data.students || [];
    const listEl = $("rosterStudentList");

    if (students.length === 0) {
      listEl.innerHTML = `
        <div class="empty-state">
          <strong>No enrolled students yet</strong>
          ${escapeHtml(c.courseCode)} currently has all ${c.maxSeats} seats open.
        </div>`;
      return;
    }

    if (isCompactView()) {
      listEl.innerHTML = `<div class="card-stack">${students.map((s) => {
        const usn = escapeHtml(s.usn || s.studentId);
        return `
          <div class="student-row-card">
            <div class="student-avatar" aria-hidden="true">${getInitials(s.name)}</div>
            <div class="student-info">
              <strong>${escapeHtml(s.name)}</strong>
              <span>${usn} &bull; ${escapeHtml(s.email)} &bull; ${escapeHtml(s.department)}</span>
            </div>
            <button class="btn-danger-outline btn-xs" data-remove-usn="${usn}" type="button">Remove</button>
          </div>
        `;
      }).join("")}</div>`;
    } else {
      listEl.innerHTML = `
        <div class="data-table-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th>USN</th>
                <th>Name</th>
                <th>Email</th>
                <th>Branch</th>
                <th>Enrolled</th>
                <th>Action</th>
              </tr>
            </thead>
            <tbody>
              ${students.map((s) => {
                const usn = escapeHtml(s.usn || s.studentId);
                return `
                  <tr>
                    <td class="mono-cell">${usn}</td>
                    <td><strong>${escapeHtml(s.name)}</strong></td>
                    <td>${escapeHtml(s.email)}</td>
                    <td>${escapeHtml(s.department)}</td>
                    <td>${formatDate(s.enrolledAt)}</td>
                    <td><button class="btn-danger-outline btn-xs" data-remove-usn="${usn}" type="button">Remove</button></td>
                  </tr>
                `;
              }).join("")}
            </tbody>
          </table>
        </div>
      `;
    }

    listEl.querySelectorAll("button[data-remove-usn]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const usn = btn.dataset.removeUsn;
        openConfirmDialog(
          "Remove Student from Course",
          `Remove ${usn} from ${c.courseCode}?`,
          "Remove",
          async () => {
            try {
              await api("/api/admin/drop", {
                method: "POST",
                body: { usn, courseCode: c.courseCode }
              });
              showToast("Student Removed", `Removed ${usn} from ${c.courseCode}.`, "info");
              await Promise.all([fetchRoster(c.courseCode), loadCourses()]);
            } catch (err) {
              showToast("Remove Failed", err.message, "error");
            }
          }
        );
      });
    });
  }

  $("downloadCsvBtn").addEventListener("click", () => {
    if (!state.currentRoster) {
      showToast("No Roster Selected", "Choose a course first to export its roster.", "info");
      return;
    }
    const { course, students } = state.currentRoster;
    if (!students || students.length === 0) {
      showToast("Empty Roster", `${course.courseCode} has no enrolled students to export.`, "info");
      return;
    }
    const rows = [
      ["CourseCode", "CourseTitle", "USN", "Name", "Email", "Branch", "EnrolledAt"],
      ...students.map((s) => [
        course.courseCode, course.title, s.usn || s.studentId, s.name, s.email, s.department, s.enrolledAt || ""
      ])
    ];
    const csv = rows.map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(",")).join("\n");
    const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `${course.courseCode}_roster.csv`;
    a.click();
    URL.revokeObjectURL(url);
    showToast("CSV Exported", `Downloaded ${course.courseCode}_roster.csv`, "success");
  });

  // ==================== FIREBASE MODAL (ADMIN ONLY) ====================
  function openFirebaseModal() {
    if (!isAdmin()) return;
    $("fbInlineError").classList.add("hidden");
    openModal("firebaseModal", "#fbDbUrl");
  }

  $("headerSyncBtn").addEventListener("click", openFirebaseModal);
  $("openFirebaseModalBtn").addEventListener("click", openFirebaseModal);
  $("closeFirebaseModal").addEventListener("click", () => closeModal("firebaseModal"));

  async function saveFirebaseConfig(databaseUrl, authSecret) {
    const saveBtn = $("fbSaveBtn");
    $("fbInlineError").classList.add("hidden");
    setButtonLoading(saveBtn, true, "Saving...");
    try {
      const fbStatus = await api("/api/firebase/config", {
        method: "POST",
        body: { databaseUrl, authSecret }
      });
      closeModal("firebaseModal");
      showToast("Sync Updated", fbStatus.lastSyncStatus || "Database settings updated.", "success");
      await loadCourses();
    } catch (err) {
      $("fbInlineError").textContent = err.message;
      $("fbInlineError").classList.remove("hidden");
    } finally {
      setButtonLoading(saveBtn, false);
    }
  }

  $("firebaseForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    await saveFirebaseConfig($("fbDbUrl").value.trim(), $("fbAuthSecret").value.trim());
  });

  $("fbClearBtn").addEventListener("click", async () => {
    $("fbDbUrl").value = "";
    $("fbAuthSecret").value = "";
    await saveFirebaseConfig("", "");
  });

  // ==================== SYSTEM AUDIT & BOOT ====================
  async function loadSystemAudit() {
    if (!isAdmin()) return;
    try {
      const audit = await api("/api/system/audit");
      state.audit = audit;
      updateAuditUI(audit);
      updateDashboardStats();
    } catch (_) {}
  }

  async function boot() {
    if (state.token) {
      try {
        const user = await api("/api/auth/me");
        state.user = user;
      } catch (_) {
        state.token = "";
        state.user = null;
        localStorage.removeItem("eduenroll_token");
      }
    }

    updateAuthUI();
    await loadCourses();
  }

  boot();
})();
