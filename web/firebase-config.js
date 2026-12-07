/**
 * Cloud Firestore Configuration (Free Spark Tier)
 * Dedicated Firebase project: gcem-course-portal-1gd
 */
window.FIREBASE_WEB_CONFIG = {
  apiKey: "",
  authDomain: "gcem-course-portal-1gd.firebaseapp.com",
  databaseURL: "https://firestore.googleapis.com/v1/projects/gcem-course-portal-1gd/databases/(default)/documents/gcem_portal/snapshot",
  projectId: "gcem-course-portal-1gd",
  storageBucket: "",
  messagingSenderId: "",
  appId: ""
};

window.isFirebaseWebConfigured = function () {
  const cfg = window.FIREBASE_WEB_CONFIG;
  return Boolean(
    cfg &&
    cfg.databaseURL &&
    cfg.databaseURL.startsWith("https://")
  );
};
