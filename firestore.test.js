const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_user_1";
const BOB_UID = "bob_user_2";
const METEO_UID = "meteo_user_3";
const SUPER_ADMIN_UID = "super_admin_uid";
const SUPER_ADMIN_EMAIL = "mohammadmahim2007@gmail.com";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("forecasts").where("status", "==", "PUBLISHED").get());
  await assertFails(unauthDb.collection("alerts").where("status", "==", "ACTIVE").get());
  await assertFails(unauthDb.collection("weather_reports").where("status", "==", "VERIFIED").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
});

test("User profile isolation, schema validation, and anti-privilege-escalation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Valid create
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Rahman",
      email: "alice@example.com",
      language: "bn",
      themeMode: "system",
      tempUnit: "C",
      windUnit: "kmh",
      pressureUnit: "hPa",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Shadow field / role escalation rejected
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      role: "SUPER_ADMIN",
      language: "en",
      themeMode: "dark",
      tempUnit: "C",
      windUnit: "kmh",
      pressureUnit: "hPa",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Cross-user PII read denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // Valid partial update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      language: "en",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAt change denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("User-scoped saved_locations and agriculture_profiles isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("saved_locations").doc("loc_dhaka").set({
      name: "Dhaka",
      country: "Bangladesh",
      adminArea: "Dhaka Division",
      latitude: 23.8103,
      longitude: 90.4125,
      alertsEnabled: true,
      primaryLocation: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("saved_locations").get()
  );

  // Bob cannot read or write Alice's saved locations
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("saved_locations").get()
  );

  // Agriculture profile create & list
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("agriculture_profiles").doc("crop_rice").set({
      cropType: "Rice",
      plantingDate: "2026-06-15",
      growthStage: "Vegetative",
      locationName: "Sylhet",
      latitude: 24.8949,
      longitude: 91.8687,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("agriculture_profiles").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("agriculture_profiles").get()
  );
});

test("RBAC email spoofing check and Super Admin role assignment", async () => {
  const now = new Date(Date.now() - 2000);

  // Unverified email spoofing Super Admin must FAIL
  const spoofDb = testEnv.authenticatedContext("spoof_uid", {
    email: SUPER_ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  await assertFails(
    spoofDb.collection("admin_roles").doc(METEO_UID).set({
      userId: METEO_UID,
      email: "meteo@example.com",
      role: "METEOROLOGIST",
      assignedBy: "spoof_uid",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Verified bootstrapped Super Admin succeeds
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(METEO_UID).set({
      userId: METEO_UID,
      email: "meteo@example.com",
      displayName: "Dr. Karim",
      role: "METEOROLOGIST",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Ordinary user cannot self-assign admin role
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("admin_roles").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      role: "ADMIN",
      assignedBy: ALICE_UID,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Manual forecasts: only meteorologist/admin can create; users can list PUBLISHED", async () => {
  const now = new Date(Date.now() - 2000);
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  const forecastPayload = {
    title: "Monsoon Heavy Rain Bulletin",
    description: "Active monsoon trough bringing heavy rainfall across Sylhet and Chattogram.",
    scopeType: "DIVISION",
    targetLocation: "Sylhet Division",
    forecastDate: "2026-11-28",
    minTemp: 23.5,
    maxTemp: 29.0,
    weatherCondition: "Heavy Rain",
    rainProbability: 85,
    rainfallEstimateMm: 45.0,
    windSpeedKmh: 28.0,
    windDirection: "SE",
    humidity: 88,
    thunderstormProbability: 60,
    hazardsSummary: "Flash flood watch in low-lying haor areas",
    overrideAutomated: false,
    status: "PUBLISHED",
    authorId: SUPER_ADMIN_UID,
    authorName: "WeatherBird Chief Meteorologist",
    createdAt: now,
    updatedAt: now,
  };

  // Ordinary user cannot create manual forecast
  await assertFails(
    aliceDb.collection("forecasts").doc("fc_unauth").set({
      ...forecastPayload,
      authorId: ALICE_UID,
    })
  );

  // Super Admin / Meteorologist succeeds
  await assertSucceeds(
    superAdminDb.collection("forecasts").doc("fc_001").set(forecastPayload)
  );

  // Authenticated user can list PUBLISHED forecasts
  await assertSucceeds(
    aliceDb.collection("forecasts").where("status", "==", "PUBLISHED").get()
  );

  // Unfiltered list by ordinary user is denied
  await assertFails(aliceDb.collection("forecasts").get());
});

test("Community weather reports: create PENDING, admin verifies, community confirms", async () => {
  const now = new Date(Date.now() - 2000);
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // Cannot create directly as VERIFIED
  await assertFails(
    aliceDb.collection("weather_reports").doc("rep_bad").set({
      userId: ALICE_UID,
      authorName: "Alice",
      eventType: "Heavy rain",
      locationName: "Dhaka",
      latitude: 23.81,
      longitude: 90.41,
      status: "VERIFIED",
      confirmCount: 0,
      disputeCount: 0,
      expiresAtMillis: Date.now() + 7200000,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid PENDING create
  await assertSucceeds(
    aliceDb.collection("weather_reports").doc("rep_001").set({
      userId: ALICE_UID,
      authorName: "Alice",
      eventType: "Heavy rain",
      locationName: "Mirpur, Dhaka",
      latitude: 23.8223,
      longitude: 90.3654,
      description: "Sudden heavy downpour with gusts",
      status: "PENDING",
      confirmCount: 0,
      disputeCount: 0,
      expiresAtMillis: Date.now() + 7200000,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Admin verifies report
  await assertSucceeds(
    superAdminDb.collection("weather_reports").doc("rep_001").update({
      status: "VERIFIED",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob confirms verified report (+1)
  await assertSucceeds(
    bobDb.collection("weather_reports").doc("rep_001").update({
      confirmCount: 1,
      disputeCount: 0,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Bob cannot jump confirmCount by +10 or tamper with description
  await assertFails(
    bobDb.collection("weather_reports").doc("rep_001").update({
      confirmCount: 11,
      disputeCount: 0,
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    bobDb.collection("weather_reports").doc("rep_001").update({
      description: "Tampered",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Verified reports query succeeds
  await assertSucceeds(
    bobDb.collection("weather_reports").where("status", "==", "VERIFIED").get()
  );

  // Super Admin can list all reports and delete moderation history cleanly
  await assertSucceeds(superAdminDb.collection("weather_reports").limit(50).get());
  await assertFails(bobDb.collection("weather_reports").doc("rep_001").delete());
  await assertSucceeds(superAdminDb.collection("weather_reports").doc("rep_001").delete());
});

test("Audit logs: no edits allowed, ordinary users/admins cannot delete, Super Admin can list and delete", async () => {
  const now = new Date(Date.now() - 2000);
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const regularAdminEmail = "regular.admin@gmail.com";
  const regularAdminDb = testEnv.authenticatedContext("reg_admin_uid", {
    email: regularAdminEmail,
    email_verified: true,
  }).firestore();

  // Assign regular ADMIN role
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(regularAdminEmail).set({
      userId: regularAdminEmail,
      email: regularAdminEmail,
      role: "ADMIN",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    superAdminDb.collection("audit_logs").doc("log_001").set({
      actorId: SUPER_ADMIN_UID,
      actorEmail: SUPER_ADMIN_EMAIL,
      action: "PUBLISH_FORECAST",
      targetCollection: "forecasts",
      targetId: "fc_001",
      details: "Published Sylhet heavy rain bulletin",
      createdAt: now,
    })
  );

  // Cannot update (alter) audit logs even as Super Admin
  await assertFails(
    superAdminDb.collection("audit_logs").doc("log_001").update({
      details: "Altered log",
    })
  );

  // Ordinary user and regular ADMIN cannot delete audit logs
  await assertFails(aliceDb.collection("audit_logs").doc("log_001").delete());
  await assertFails(regularAdminDb.collection("audit_logs").doc("log_001").delete());

  // Ordinary user cannot write audit logs
  await assertFails(
    aliceDb.collection("audit_logs").doc("log_002").set({
      actorId: ALICE_UID,
      actorEmail: "alice@example.com",
      action: "FAKE",
      targetCollection: "forecasts",
      targetId: "fc_001",
      details: "Unauthorized",
      createdAt: now,
    })
  );

  // Super Admin can list and delete audit logs
  await assertSucceeds(superAdminDb.collection("audit_logs").limit(60).get());
  await assertSucceeds(superAdminDb.collection("audit_logs").doc("log_001").delete());
});

test("Per-account AI daily quota: isolated by UID, bounded +1/-1 updates, anti-cheat delete/reset denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const dateKey = "2026-12-08";
  const now = new Date(Date.now() - 2000);

  const aliceQuotaRef = aliceDb.collection("users").doc(ALICE_UID).collection("ai_quota").doc(dateKey);
  const bobQuotaRef = bobDb.collection("users").doc(BOB_UID).collection("ai_quota").doc(dateKey);

  // Unauthenticated access denied
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("ai_quota").doc(dateKey).get());

  // Alice creates today's quota record with usedCount = 1
  await assertSucceeds(
    aliceQuotaRef.set({
      userId: ALICE_UID,
      dateKey,
      usedCount: 1,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice increments by +1 (to 2)
  await assertSucceeds(
    aliceQuotaRef.update({
      usedCount: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice cannot jump from 2 to 0 (multi-step reset anti-cheat)
  await assertFails(
    aliceQuotaRef.update({
      usedCount: 0,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Alice can do a single-request failure refund (-1, from 2 to 1)
  await assertSucceeds(
    aliceQuotaRef.update({
      usedCount: 1,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Alice cannot delete quota doc to reset limit
  await assertFails(aliceQuotaRef.delete());

  // Bob cannot read or overwrite Alice's quota
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ai_quota").doc(dateKey).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("ai_quota").doc(dateKey).update({
      usedCount: 2,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Bob independently gets his own fresh quota starting at 1
  await assertSucceeds(
    bobQuotaRef.set({
      userId: BOB_UID,
      dateKey,
      usedCount: 1,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Per-account AI chat history: owner CRUD succeeds, cross-user and immutable field tampering denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const sessionId = "chat_1765000000000";
  const now = new Date(Date.now() - 2000);

  const aliceChatRef = aliceDb.collection("users").doc(ALICE_UID).collection("ai_chats").doc(sessionId);

  // Unauthenticated access denied
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("ai_chats").get());

  // Valid create by owner
  await assertSucceeds(
    aliceChatRef.set({
      userId: ALICE_UID,
      title: "আজকের আবহাওয়া",
      preview: "ওয়ালাইকুমুস সালাম! আজ রংপুরে আকাশ পরিষ্কার।",
      locationName: "Rangpur",
      messageCount: 2,
      messagesJson: JSON.stringify([
        { u: true, t: "আসসালামু আলাইকুম", ts: 1765000000000 },
        { u: false, t: "ওয়ালাইকুমুস সালাম!", ts: 1765000000001 },
      ]),
      createdAtMillis: 1765000000000,
      updatedAtMillis: 1765000000001,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Owner can list & update own chat
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("ai_chats").orderBy("updatedAtMillis", "desc").get()
  );
  await assertSucceeds(
    aliceChatRef.update({
      preview: "আজ বৃষ্টি হওয়ার সম্ভাবনা কম।",
      messageCount: 4,
      messagesJson: JSON.stringify([
        { u: true, t: "আসসালামু আলাইকুম", ts: 1765000000000 },
        { u: false, t: "ওয়ালাইকুমুস সালাম!", ts: 1765000000001 },
      ]),
      updatedAtMillis: 1765000050000,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAtMillis change denied
  await assertFails(
    aliceChatRef.update({
      createdAtMillis: 1765999999999,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Cross-user read/write/delete denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ai_chats").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ai_chats").doc(sessionId).delete());

  // Owner can delete own chat
  await assertSucceeds(aliceChatRef.delete());
});

test("User CRM profile fields (Phone Hint, occupation, consent, GPS) & Super Admin directory listing", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const spoofAdminDb = testEnv.authenticatedContext("spoof_admin", {
    email: SUPER_ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  // Full CRM profile create succeeds for owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Rahim Mia",
      email: "rahim@example.com",
      phoneNumber: "+8801712345678",
      phoneSource: "GOOGLE_HINT",
      occupation: "FARMER",
      outreachConsent: true,
      locationName: "Bogura",
      adminArea: "Rajshahi Division",
      country: "Bangladesh",
      latitude: 24.8465,
      longitude: 89.3773,
      appVersion: "1.0",
      language: "bn",
      themeMode: "system",
      tempUnit: "C",
      windUnit: "kmh",
      pressureUnit: "hPa",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Invalid occupation enum or oversized phoneNumber rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      occupation: "SUPER_HACKER",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      phoneNumber: "+880171234567890123456789012345",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      latitude: 120.5,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Permanent Initial User DB lock: existing non-empty initial fields CANNOT be overwritten on re-login!
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      occupation: "BUSINESS",
      updatedAt: new Date(Date.now() - 300),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      phoneNumber: "+8801999999999",
      updatedAt: new Date(Date.now() - 300),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      locationName: "Rajshahi",
      latitude: 24.3745,
      longitude: 88.6042,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Updating client preferences (language, themeMode, appVersion) still succeeds cleanly
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      language: "en",
      themeMode: "light",
      appVersion: "1.1",
      updatedAt: new Date(Date.now() - 250),
    })
  );

  // Backfilling initially missing fields ONCE (e.g. first GPS fix after signup) succeeds, then locks
  await assertSucceeds(
    bobDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob Hasan",
      email: "bob@example.com",
      occupation: "UNSPECIFIED",
      language: "bn",
      themeMode: "light",
      tempUnit: "C",
      windUnit: "kmh",
      pressureUnit: "hPa",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("users").doc(BOB_UID).update({
      phoneNumber: "+8801812345678",
      phoneSource: "GOOGLE_HINT",
      occupation: "GENERAL",
      locationName: "Thakurgaon",
      latitude: 26.0337,
      longitude: 88.4617,
      updatedAt: new Date(Date.now() - 200),
    })
  );
  // Once backfilled, Bob's initial fields are now permanently locked too!
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).update({
      locationName: "Dhaka",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // PII isolation: Bob cannot read or list all users; spoofed email cannot list all users
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").limit(200).get());
  await assertFails(spoofAdminDb.collection("users").limit(200).get());

  // Verified Bootstrapped Super Admin can list all users for Admin User Directory & CSV export
  await assertSucceeds(superAdminDb.collection("users").limit(200).get());
});

test("App release & force-update config: public single-doc get for release, admin-only write, strict schema", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  const validReleasePayload = {
    latestVersionCode: 2,
    minRequiredVersionCode: 2,
    latestVersionName: "2.0",
    forceUpdate: true,
    downloadUrl: "https://kaktarua.org/download",
    titleBn: "নতুন আপডেট উপলব্ধ (v2.0)",
    titleEn: "New Update Available (v2.0)",
    messageBn: "নতুন ভার্সন ইনস্টল করে নিরবচ্ছিন্ন সেবা উপভোগ করুন।",
    messageEn: "Install the latest version to continue using Kaktarua.",
    updatedBy: SUPER_ADMIN_UID,
    createdAt: now,
    updatedAt: now,
  };

  // Ordinary user and unauthenticated user cannot write or list app_config
  await assertFails(unauthDb.collection("app_config").doc("release").set(validReleasePayload));
  await assertFails(
    aliceDb.collection("app_config").doc("release").set({
      ...validReleasePayload,
      updatedBy: ALICE_UID,
    })
  );
  await assertFails(unauthDb.collection("app_config").get());
  await assertFails(aliceDb.collection("app_config").get());

  // Invalid download URL or minRequiredVersionCode > latestVersionCode rejected even for Super Admin
  await assertFails(
    superAdminDb.collection("app_config").doc("release").set({
      ...validReleasePayload,
      downloadUrl: "javascript:alert(1)",
    })
  );
  await assertFails(
    superAdminDb.collection("app_config").doc("release").set({
      ...validReleasePayload,
      minRequiredVersionCode: 5,
    })
  );

  // Super Admin creates /app_config/release
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("release").set(validReleasePayload)
  );

  // Both guest (unauthenticated) and signed-in users can read the single release document
  await assertSucceeds(unauthDb.collection("app_config").doc("release").get());
  await assertSucceeds(aliceDb.collection("app_config").doc("release").get());

  // Other document IDs in app_config remain denied
  await assertFails(unauthDb.collection("app_config").doc("secret_config").get());

  // Super Admin partial update succeeds (preserving createdAt)
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("release").update({
      latestVersionCode: 3,
      minRequiredVersionCode: 2,
      latestVersionName: "3.0",
      forceUpdate: false,
      updatedBy: SUPER_ADMIN_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Deleting /app_config/release is forbidden even for Super Admin
  await assertFails(superAdminDb.collection("app_config").doc("release").delete());
});

test("Cloud Live Control & Global Kill-Switch (/app_config/live_control): public single-doc get, admin-only write, strict schema", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  const validLivePayload = {
    appShutdownEnabled: false,
    shutdownTitleBn: "সেবা সাময়িকভাবে বন্ধ",
    shutdownTitleEn: "Service Temporarily Paused",
    shutdownMessageBn: "রক্ষণাবেক্ষণের কাজ চলছে, কিছুক্ষণ পর চেষ্টা করুন।",
    shutdownMessageEn: "Maintenance in progress, please try again soon.",
    shutdownSupportUrl: "https://kaktarua.org",
    bannerEnabled: true,
    bannerSeverity: "WARNING",
    bannerTitleBn: "ঘূর্ণিঝড় সতর্কতা",
    bannerTitleEn: "Cyclone Watch",
    bannerBodyBn: "উপকূলীয় এলাকায় ঝড়ো হাওয়ার সম্ভাবনা।",
    bannerBodyEn: "Gusty winds likely along coastal districts.",
    bannerActionUrl: "https://kaktarua.org/alerts",
    aiAssistantEnabled: true,
    communityReportsEnabled: false,
    seedNurseryEnabled: false,
    weatherCardsEnabled: true,
    agricultureEnabled: true,
    radarMapEnabled: true,
    appDownloadUrl: "https://kwb.pro.bd",
    websiteUrl: "https://kaktarua.org",
    customRadarEnabled: true,
    customRadarNameBn: "বিশেষ লাইভ রাডার",
    customRadarNameEn: "Special Live Radar",
    customRadarUrl: "https://www.weatherandradar.com/weather-map/thakurgaon/4309483",
    updatedBy: SUPER_ADMIN_UID,
    createdAt: now,
    updatedAt: now,
  };

  // Unauthenticated and regular users cannot write or list /app_config
  await assertFails(unauthDb.collection("app_config").doc("live_control").set(validLivePayload));
  await assertFails(
    aliceDb.collection("app_config").doc("live_control").set({
      ...validLivePayload,
      updatedBy: ALICE_UID,
    })
  );
  await assertFails(unauthDb.collection("app_config").get());
  await assertFails(aliceDb.collection("app_config").get());

  // Malformed severity or unsafe URL scheme rejected even for Super Admin
  await assertFails(
    superAdminDb.collection("app_config").doc("live_control").set({
      ...validLivePayload,
      bannerSeverity: "CRITICAL_INVALID",
    })
  );
  await assertFails(
    superAdminDb.collection("app_config").doc("live_control").set({
      ...validLivePayload,
      customRadarUrl: "javascript:alert(1)",
    })
  );
  await assertFails(
    superAdminDb.collection("app_config").doc("live_control").set({
      ...validLivePayload,
      extraTamperedKey: true,
    })
  );

  // Super Admin creates /app_config/live_control
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("live_control").set(validLivePayload)
  );

  // Guest and signed-in users can read the single live_control doc
  await assertSucceeds(unauthDb.collection("app_config").doc("live_control").get());
  await assertSucceeds(aliceDb.collection("app_config").doc("live_control").get());

  // Super Admin activates Global Kill-Switch and unlocks Community live (preserving createdAt)
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("live_control").update({
      appShutdownEnabled: true,
      communityReportsEnabled: true,
      bannerActionUrl: "",
      updatedBy: SUPER_ADMIN_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAt tampering denied
  await assertFails(
    superAdminDb.collection("app_config").doc("live_control").update({
      createdAt: new Date(Date.now() - 300),
      updatedBy: SUPER_ADMIN_UID,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Deleting /app_config/live_control is forbidden
  await assertFails(superAdminDb.collection("app_config").doc("live_control").delete());
});

test("Gmail-only RBAC role assignment: no UID required, verified Gmail activates permissions, spoofed unverified email denied", async () => {
  const now = new Date(Date.now() - 2000);
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  const teamEmail = "partner.admin@gmail.com";
  const partnerVerifiedDb = testEnv.authenticatedContext("random_new_uid_999", {
    email: "Partner.Admin@gmail.com", // mixed case must match lowercase key!
    email_verified: true,
  }).firestore();
  const partnerUnverifiedDb = testEnv.authenticatedContext("spoof_uid_888", {
    email: teamEmail,
    email_verified: false,
  }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@gmail.com",
    email_verified: true,
  }).firestore();

  // Super Admin assigns ADMIN role using ONLY lowercase Gmail as doc ID (no UID!)
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(teamEmail).set({
      userId: teamEmail,
      email: teamEmail,
      displayName: "Partner Admin",
      role: "ADMIN",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Verified Gmail user can read their own Gmail-keyed role doc (even with mixed case token email)
  await assertSucceeds(partnerVerifiedDb.collection("admin_roles").doc(teamEmail).get());

  // Unverified spoofed user and unrelated Alice CANNOT read partner's role doc
  await assertFails(partnerUnverifiedDb.collection("admin_roles").doc(teamEmail).get());
  await assertFails(aliceDb.collection("admin_roles").doc(teamEmail).get());

  // Verified Gmail ADMIN immediately gains real ADMIN write power on /app_config/live_control
  await assertSucceeds(
    partnerVerifiedDb.collection("app_config").doc("live_control").set({
      appShutdownEnabled: false,
      bannerEnabled: false,
      bannerSeverity: "INFO",
      aiAssistantEnabled: true,
      communityReportsEnabled: false,
      seedNurseryEnabled: false,
      weatherCardsEnabled: true,
      agricultureEnabled: true,
      radarMapEnabled: true,
      customRadarEnabled: false,
      updatedBy: "random_new_uid_999",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Unverified spoofed Gmail is DENIED admin write power
  await assertFails(
    partnerUnverifiedDb.collection("app_config").doc("live_control").update({
      appShutdownEnabled: true,
      updatedBy: "spoof_uid_888",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Regular ADMIN cannot assign or revoke roles (Super Admin only)
  await assertFails(
    partnerVerifiedDb.collection("admin_roles").doc("other@gmail.com").set({
      userId: "other@gmail.com",
      email: "other@gmail.com",
      role: "ADMIN",
      assignedBy: "random_new_uid_999",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Super Admin updates role to SUPER_ADMIN and then revokes it cleanly
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(teamEmail).update({
      role: "SUPER_ADMIN",
      assignedBy: SUPER_ADMIN_UID,
      updatedAt: new Date(Date.now() - 300),
    })
  );
  await assertSucceeds(superAdminDb.collection("admin_roles").doc(teamEmail).delete());
});

test("Live Statistics telemetry (/app_devices): non-PII heartbeat allowed, reads strictly for SUPER_ADMIN/ADMIN or viewLiveStats switch", async () => {
  const now = new Date(Date.now() - 2000);
  const nowMillis = Date.now() - 2000;
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const adminEmail = "stats.admin@gmail.com";
  const adminDb = testEnv.authenticatedContext("stats_admin_uid", {
    email: adminEmail,
    email_verified: true,
  }).firestore();
  const metEmail = "stats.met@gmail.com";
  const metDb = testEnv.authenticatedContext("stats_met_uid", {
    email: metEmail,
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(adminEmail).set({
      userId: adminEmail,
      email: adminEmail,
      role: "ADMIN",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(metEmail).set({
      userId: metEmail,
      email: metEmail,
      role: "METEOROLOGIST",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  const deviceId = "dev_a1b2c3d4e5f6a1b2c3d4e5f6";
  // Guest device can register its non-PII install & presence heartbeat
  await assertSucceeds(
    unauthDb.collection("app_devices").doc(deviceId).set({
      deviceId,
      online: true,
      signedIn: false,
      appVersion: "1.0",
      deviceModel: "Samsung Galaxy A54",
      firstInstallMillis: nowMillis - 86400000,
      lastActiveMillis: nowMillis,
      firstSeenAt: now,
      lastSeenAt: now,
    })
  );

  // Device heartbeat update succeeds when immutable fields are preserved
  await assertSucceeds(
    unauthDb.collection("app_devices").doc(deviceId).update({
      online: false,
      signedIn: true,
      appVersion: "1.1",
      deviceModel: "Samsung Galaxy A54",
      lastActiveMillis: nowMillis + 500,
      lastSeenAt: new Date(Date.now() - 500),
    })
  );

  // Invalid device ID format or arbitrary PII field rejected
  await assertFails(
    unauthDb.collection("app_devices").doc("bad_id").set({
      deviceId: "bad_id",
      online: true,
      signedIn: false,
      appVersion: "1.0",
      deviceModel: "Pixel",
      firstInstallMillis: nowMillis,
      lastActiveMillis: nowMillis,
      firstSeenAt: now,
      lastSeenAt: now,
    })
  );
  await assertFails(
    unauthDb.collection("app_devices").doc(deviceId).update({
      email: "pii@example.com",
      lastSeenAt: new Date(Date.now() - 400),
    })
  );

  // Delete is strictly denied even for Super Admin
  await assertFails(superAdminDb.collection("app_devices").doc(deviceId).delete());

  // Unauthenticated, regular user, and default Meteorologist CANNOT read/list telemetry
  await assertFails(unauthDb.collection("app_devices").get());
  await assertFails(aliceDb.collection("app_devices").get());
  await assertFails(metDb.collection("app_devices").get());

  // SUPER_ADMIN and ADMIN CAN list live device telemetry
  await assertSucceeds(superAdminDb.collection("app_devices").get());
  await assertSucceeds(adminDb.collection("app_devices").get());
});

test("Super Admin Role Permissions Switch Matrix (/app_config/role_permissions): Super Admin only writes & dynamic server-side enforcement", async () => {
  const now = new Date(Date.now() - 2000);
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const adminEmail = "switch.admin@gmail.com";
  const adminDb = testEnv.authenticatedContext("switch_admin_uid", {
    email: adminEmail,
    email_verified: true,
  }).firestore();
  const obsEmail = "switch.obs@gmail.com";
  const obsDb = testEnv.authenticatedContext("switch_obs_uid", {
    email: obsEmail,
    email_verified: true,
  }).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(adminEmail).set({
      userId: adminEmail,
      email: adminEmail,
      role: "ADMIN",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(obsEmail).set({
      userId: obsEmail,
      email: obsEmail,
      role: "WEATHER_OBSERVER",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  const makePerms = (overrides = {}) => ({
    accessAdminPanel: false,
    viewLiveStats: false,
    manageLiveControl: false,
    manageAppUpdates: false,
    manageForecasts: false,
    manageAlerts: false,
    moderateCommunity: false,
    viewAuditLogs: false,
    manageApiConfig: false,
    submitCommunityReport: true,
    useAiAssistant: true,
    ...overrides,
  });

  const matrixPayload = {
    admin: makePerms({
      accessAdminPanel: true,
      viewLiveStats: true,
      manageLiveControl: false,
      manageAppUpdates: true,
      manageForecasts: true,
      manageAlerts: true,
      moderateCommunity: true,
      viewAuditLogs: true,
      manageApiConfig: true,
    }),
    meteorologist: makePerms({
      accessAdminPanel: true,
      manageForecasts: true,
      manageAlerts: true,
      moderateCommunity: true,
      viewAuditLogs: true,
    }),
    weather_observer: makePerms({
      accessAdminPanel: true,
      viewLiveStats: true,
      manageAlerts: true,
    }),
    user: makePerms(),
    updatedBy: SUPER_ADMIN_UID,
    createdAt: now,
    updatedAt: now,
  };

  // Regular ADMIN cannot write /app_config/role_permissions
  await assertFails(
    adminDb.collection("app_config").doc("role_permissions").set({
      ...matrixPayload,
      updatedBy: "switch_admin_uid",
    })
  );

  // SUPER_ADMIN creates /app_config/role_permissions
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("role_permissions").set(matrixPayload)
  );

  // Unauthenticated cannot read role_permissions; signed-in users can read it
  await assertFails(unauthDb.collection("app_config").doc("role_permissions").get());
  await assertSucceeds(obsDb.collection("app_config").doc("role_permissions").get());

  // Dynamic grant works server-side: WEATHER_OBSERVER can now list /app_devices AND issue alerts!
  await assertSucceeds(obsDb.collection("app_devices").get());
  await assertSucceeds(
    obsDb.collection("alerts").doc("obs_alert_01").set({
      title: "Severe Squall Line",
      alertType: "Thunderstorm",
      severity: "WARNING",
      location: "Rangpur",
      description: "Strong winds and lightning approaching quickly.",
      expectedImpact: "Power outage and tree damage.",
      recommendedActions: "Stay indoors away from open fields.",
      source: "Kaktarua Field Desk",
      publishedBy: "Field Observer",
      publishedById: "switch_obs_uid",
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Dynamic revoke works server-side: ADMIN now blocked from writing /app_config/live_control!
  await assertFails(
    adminDb.collection("app_config").doc("live_control").set({
      appShutdownEnabled: true,
      bannerEnabled: false,
      bannerSeverity: "INFO",
      aiAssistantEnabled: true,
      communityReportsEnabled: false,
      seedNurseryEnabled: false,
      weatherCardsEnabled: true,
      agricultureEnabled: true,
      radarMapEnabled: true,
      customRadarEnabled: false,
      updatedBy: "switch_admin_uid",
      createdAt: now,
      updatedAt: now,
    })
  );

  // SUPER_ADMIN always keeps full control unconditionally
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("live_control").set({
      appShutdownEnabled: false,
      bannerEnabled: false,
      bannerSeverity: "INFO",
      aiAssistantEnabled: true,
      communityReportsEnabled: false,
      seedNurseryEnabled: false,
      weatherCardsEnabled: true,
      agricultureEnabled: true,
      radarMapEnabled: true,
      customRadarEnabled: false,
      updatedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Real-time Community Live Chat (/live_chat_messages): signed-in messaging, Admin highlight anti-spoofing, and moderation delete", async () => {
  const now = new Date(Date.now() - 2000);
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice.chat@gmail.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob.chat@gmail.com",
    email_verified: true,
  }).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const adminEmail = "chat.admin@gmail.com";
  const adminDb = testEnv.authenticatedContext("chat_admin_uid", {
    email: adminEmail,
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(adminEmail).set({
      userId: adminEmail,
      email: adminEmail,
      role: "ADMIN",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Unauthenticated read/write denied
  await assertFails(unauthDb.collection("live_chat_messages").get());
  await assertFails(
    unauthDb.collection("live_chat_messages").doc("msg_unauth").set({
      userId: "guest",
      senderName: "Guest",
      senderRole: "USER",
      text: "Hello",
      createdAt: now,
    })
  );

  // Regular user posts a message as USER -> succeeds
  await assertSucceeds(
    aliceDb.collection("live_chat_messages").doc("msg_alice_1").set({
      userId: ALICE_UID,
      senderName: "Alice Rahman",
      senderRole: "USER",
      locationName: "Thakurgaon",
      text: "ঠাকুরগাঁওয়ে হালকা বৃষ্টি শুরু হয়েছে।",
      createdAt: now,
    })
  );

  // Regular user attempting to spoof ADMIN, SUPER_ADMIN, or METEOROLOGIST badge -> DENIED!
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_spoof_admin").set({
      userId: ALICE_UID,
      senderName: "Fake Admin",
      senderRole: "ADMIN",
      text: "Fake warning",
      createdAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_spoof_super").set({
      userId: ALICE_UID,
      senderName: "Fake Super Admin",
      senderRole: "SUPER_ADMIN",
      text: "Fake super warning",
      createdAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_spoof_met").set({
      userId: ALICE_UID,
      senderName: "Fake Meteorologist",
      senderRole: "METEOROLOGIST",
      text: "Fake bulletin",
      createdAt: now,
    })
  );

  // Real ADMIN posts with highlighted ADMIN badge -> succeeds!
  await assertSucceeds(
    adminDb.collection("live_chat_messages").doc("msg_admin_1").set({
      userId: "chat_admin_uid",
      senderName: "Kaktarua Desk",
      senderRole: "ADMIN",
      locationName: "Dhaka",
      text: "উত্তরাঞ্চলে আগামী ২ ঘণ্টায় বজ্রসহ বৃষ্টির সম্ভাবনা রয়েছে।",
      createdAt: now,
    })
  );

  // Real SUPER_ADMIN posts with SUPER_ADMIN badge -> succeeds!
  await assertSucceeds(
    superAdminDb.collection("live_chat_messages").doc("msg_super_1").set({
      userId: SUPER_ADMIN_UID,
      senderName: "Chief Desk",
      senderRole: "SUPER_ADMIN",
      text: "অফিশিয়াল আপডেট চালু আছে।",
      createdAt: now,
    })
  );

  // Signed-in users can read live chat stream
  await assertSucceeds(bobDb.collection("live_chat_messages").limit(50).get());

  // Updating an existing message is forbidden (immutable chat log)
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_alice_1").update({
      text: "Edited",
    })
  );

  // Bob cannot delete Alice's message; Admin CAN delete Alice's message; Bob CAN delete his own
  await assertFails(bobDb.collection("live_chat_messages").doc("msg_alice_1").delete());
  await assertSucceeds(adminDb.collection("live_chat_messages").doc("msg_alice_1").delete());
  await assertSucceeds(
    bobDb.collection("live_chat_messages").doc("msg_bob_1").set({
      userId: BOB_UID,
      senderName: "Bob",
      senderRole: "USER",
      text: "আকাশ মেঘলা",
      createdAt: now,
    })
  );
  await assertSucceeds(bobDb.collection("live_chat_messages").doc("msg_bob_1").delete());
});

test("Facebook-Page-Style Per-User customPermissions on /admin_roles/{email}: individual overrides take precedence server-side", async () => {
  const now = new Date(Date.now() - 2000);
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const customAdminEmail = "custom.admin@gmail.com";
  const customAdminDb = testEnv.authenticatedContext("custom_admin_uid", {
    email: customAdminEmail,
    email_verified: true,
  }).firestore();

  const customPerms = {
    accessAdminPanel: true,
    viewLiveStats: true,
    manageLiveControl: false,
    manageAppUpdates: false,
    manageForecasts: true,
    manageAlerts: true,
    moderateCommunity: true,
    viewAuditLogs: true,
    manageApiConfig: false,
    submitCommunityReport: true,
    useAiAssistant: true,
  };

  // Super Admin assigns ADMIN role with per-user customPermissions map
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(customAdminEmail).set({
      userId: customAdminEmail,
      email: customAdminEmail,
      displayName: "Restricted Admin",
      role: "ADMIN",
      assignedBy: SUPER_ADMIN_UID,
      customPermissions: customPerms,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Restricted Admin CAN read live stats (switch ON)
  await assertSucceeds(customAdminDb.collection("app_devices").get());

  // Restricted Admin is DENIED writing /app_config/live_control (switch OFF despite being ADMIN!)
  await assertFails(
    customAdminDb.collection("app_config").doc("live_control").set({
      appShutdownEnabled: true,
      bannerEnabled: false,
      bannerSeverity: "INFO",
      aiAssistantEnabled: true,
      communityReportsEnabled: false,
      seedNurseryEnabled: false,
      weatherCardsEnabled: true,
      agricultureEnabled: true,
      radarMapEnabled: true,
      customRadarEnabled: false,
      updatedBy: "custom_admin_uid",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Super Admin toggles manageLiveControl ON for this user -> now succeeds!
  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(customAdminEmail).update({
      customPermissions: { ...customPerms, manageLiveControl: true },
      assignedBy: SUPER_ADMIN_UID,
      updatedAt: new Date(Date.now() - 300),
    })
  );
  await assertSucceeds(
    customAdminDb.collection("app_config").doc("live_control").set({
      appShutdownEnabled: false,
      bannerEnabled: false,
      bannerSeverity: "INFO",
      aiAssistantEnabled: true,
      communityReportsEnabled: false,
      seedNurseryEnabled: false,
      weatherCardsEnabled: true,
      agricultureEnabled: true,
      radarMapEnabled: true,
      customRadarEnabled: false,
      updatedBy: "custom_admin_uid",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Live Community Chat real-time presence (/live_chat_presence), photo attachments, and moderation reporting (/live_chat_reports)", async () => {
  const now = new Date(Date.now() - 2000);
  const nowMillis = Date.now() - 2000;
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice.community@gmail.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob.community@gmail.com",
    email_verified: true,
  }).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const modEmail = "chat.mod@gmail.com";
  const modDb = testEnv.authenticatedContext("chat_mod_uid", {
    email: modEmail,
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    superAdminDb.collection("admin_roles").doc(modEmail).set({
      userId: modEmail,
      email: modEmail,
      role: "METEOROLOGIST",
      assignedBy: SUPER_ADMIN_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  // 1. Real-time presence (/live_chat_presence/{userId})
  await assertFails(unauthDb.collection("live_chat_presence").get());
  await assertSucceeds(
    aliceDb.collection("live_chat_presence").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Rahman",
      active: true,
      lastSeenMillis: nowMillis,
      lastSeenAt: now,
    })
  );
  // Cross-user presence overwrite or deletion denied
  await assertFails(
    bobDb.collection("live_chat_presence").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Spoofed",
      active: false,
      lastSeenMillis: nowMillis,
      lastSeenAt: now,
    })
  );
  await assertFails(bobDb.collection("live_chat_presence").doc(ALICE_UID).delete());
  // Signed-in Bob can observe online users; Alice clears her own presence on exit
  await assertSucceeds(bobDb.collection("live_chat_presence").where("active", "==", true).get());
  await assertSucceeds(aliceDb.collection("live_chat_presence").doc(ALICE_UID).delete());

  // 2. Photo attachments in /live_chat_messages (photo-only AND photo+caption)
  const sampleB64 = "A".repeat(120);
  await assertSucceeds(
    aliceDb.collection("live_chat_messages").doc("msg_photo_only").set({
      userId: ALICE_UID,
      senderName: "Alice Rahman",
      senderRole: "USER",
      locationName: "Thakurgaon",
      text: "",
      imageData: sampleB64,
      createdAt: now,
    })
  );
  // Empty text WITHOUT imageData rejected; oversized imageData (>260,000) rejected
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_empty_bad").set({
      userId: ALICE_UID,
      senderName: "Alice Rahman",
      senderRole: "USER",
      text: "",
      createdAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_huge_img").set({
      userId: ALICE_UID,
      senderName: "Alice Rahman",
      senderRole: "USER",
      text: "Huge",
      imageData: "A".repeat(260001),
      createdAt: now,
    })
  );

  // 3. Report to Admin (/live_chat_reports/{reportId})
  await assertFails(unauthDb.collection("live_chat_reports").get());
  await assertSucceeds(
    bobDb.collection("live_chat_reports").doc("chat_rep_1").set({
      messageId: "msg_photo_only",
      messageText: "",
      hasImage: true,
      senderId: ALICE_UID,
      senderName: "Alice Rahman",
      reporterId: BOB_UID,
      reporterName: "Bob Hasan",
      reporterEmail: "bob.community@gmail.com",
      reason: "Spam or unwanted ad",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );
  // Cannot create report directly as DISMISSED or list all reports as ordinary user
  await assertFails(
    bobDb.collection("live_chat_reports").doc("chat_rep_bad").set({
      messageId: "msg_photo_only",
      messageText: "",
      hasImage: true,
      senderId: ALICE_UID,
      senderName: "Alice Rahman",
      reporterId: BOB_UID,
      reporterName: "Bob Hasan",
      reason: "Spam",
      status: "DISMISSED",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(bobDb.collection("live_chat_reports").get());

  // Meteorologist (default moderateCommunity=true) can list reports, delete offending chat message, and mark MESSAGE_DELETED
  await assertSucceeds(modDb.collection("live_chat_reports").limit(60).get());
  await assertSucceeds(modDb.collection("live_chat_messages").doc("msg_photo_only").delete());
  await assertSucceeds(
    modDb.collection("live_chat_reports").doc("chat_rep_1").update({
      status: "MESSAGE_DELETED",
      reviewedBy: "chat_mod_uid",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Only Super Admin can permanently delete chat report history
  await assertFails(modDb.collection("live_chat_reports").doc("chat_rep_1").delete());
  await assertSucceeds(superAdminDb.collection("live_chat_reports").doc("chat_rep_1").delete());
});

test("Self-Updating Bangladesh Admin Dataset (/app_config/bd_admin_data): public single-doc get, admin-only write, HTTPS URL & schema validation", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const superAdminDb = testEnv.authenticatedContext(SUPER_ADMIN_UID, {
    email: SUPER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  const validPayload = {
    data_version: 2026122902,
    datasetUrl: "https://kaktarua.org/data/bd_admin_data_v2.json",
    updatedBy: SUPER_ADMIN_UID,
    createdAt: now,
    updatedAt: now,
  };

  // Unauthenticated and regular users cannot write or list /app_config
  await assertFails(unauthDb.collection("app_config").doc("bd_admin_data").set(validPayload));
  await assertFails(
    aliceDb.collection("app_config").doc("bd_admin_data").set({
      ...validPayload,
      updatedBy: ALICE_UID,
    })
  );
  await assertFails(unauthDb.collection("app_config").get());

  // Non-HTTPS URL or invalid data_version or extra key rejected even for Super Admin
  await assertFails(
    superAdminDb.collection("app_config").doc("bd_admin_data").set({
      ...validPayload,
      datasetUrl: "http://insecure.example.com/bd.json",
    })
  );
  await assertFails(
    superAdminDb.collection("app_config").doc("bd_admin_data").set({
      ...validPayload,
      data_version: 0,
    })
  );
  await assertFails(
    superAdminDb.collection("app_config").doc("bd_admin_data").set({
      ...validPayload,
      unexpectedField: "nope",
    })
  );

  // Super Admin creates /app_config/bd_admin_data
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("bd_admin_data").set(validPayload)
  );

  // Guest and signed-in users can read the single bd_admin_data doc for silent background sync
  await assertSucceeds(unauthDb.collection("app_config").doc("bd_admin_data").get());
  await assertSucceeds(aliceDb.collection("app_config").doc("bd_admin_data").get());

  // Admin updates data_version cleanly while preserving immutable createdAt
  await assertSucceeds(
    superAdminDb.collection("app_config").doc("bd_admin_data").update({
      data_version: 2026122903,
      datasetJson: "{\"data_version\":2026122903,\"divisions\":[],\"districts\":[]}",
      updatedBy: SUPER_ADMIN_UID,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Deleting /app_config/bd_admin_data is strictly forbidden
  await assertFails(superAdminDb.collection("app_config").doc("bd_admin_data").delete());
});

test("Live Community Chat Google profile avatars, self-only 6 reactions, and Messenger-style read receipts (/live_chat_read_receipts)", async () => {
  const now = new Date(Date.now() - 2000);
  const nowMillis = Date.now() - 2000;
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice.react@gmail.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob.react@gmail.com",
    email_verified: true,
  }).firestore();
  const alicePhoto = "https://lh3.googleusercontent.com/a/alice-avatar-photo=s96-c";
  const bobPhoto = "https://lh3.googleusercontent.com/a/bob-avatar-photo=s96-c";

  // 1. Presence with Google profile photo URL
  await assertSucceeds(
    aliceDb.collection("live_chat_presence").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Rahman",
      photoUrl: alicePhoto,
      active: true,
      lastSeenMillis: nowMillis,
      lastSeenAt: now,
    })
  );
  // Non-HTTPS photoUrl rejected
  await assertFails(
    aliceDb.collection("live_chat_presence").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Rahman",
      photoUrl: "http://insecure.example.com/pic.jpg",
      active: true,
      lastSeenMillis: nowMillis,
      lastSeenAt: now,
    })
  );

  // 2. Message created with senderPhotoUrl (no initial reactions field — tests legacy compatibility too)
  await assertSucceeds(
    aliceDb.collection("live_chat_messages").doc("msg_react_1").set({
      userId: ALICE_UID,
      senderName: "Alice Rahman",
      senderRole: "USER",
      senderPhotoUrl: alicePhoto,
      locationName: "Rangpur",
      text: "আকাশ মেঘলা, হালকা বাতাস বইছে!",
      createdAt: now,
    })
  );

  // 3. Self-only reactions: test all 6 supported reactions (LOVE, SAD, CARE, ANGRY, DISLIKE, LIKE)
  const validReactions = ["LOVE", "SAD", "CARE", "ANGRY", "DISLIKE", "LIKE"];
  for (const r of validReactions) {
    await assertSucceeds(
      bobDb.collection("live_chat_messages").doc("msg_react_1").update({
        [`reactions.${BOB_UID}`]: r,
      })
    );
  }
  // Alice adds her own reaction alongside Bob's
  await assertSucceeds(
    aliceDb.collection("live_chat_messages").doc("msg_react_1").update({
      [`reactions.${ALICE_UID}`]: "LOVE",
    })
  );
  // Invalid reaction type rejected
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_react_1").update({
      [`reactions.${ALICE_UID}`]: "HAHA",
    })
  );
  // Alice CANNOT overwrite or remove Bob's reaction
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_react_1").update({
      [`reactions.${BOB_UID}`]: "ANGRY",
    })
  );
  // Alice CANNOT tamper with message text during a reaction update
  await assertFails(
    aliceDb.collection("live_chat_messages").doc("msg_react_1").update({
      text: "Tampered message",
      [`reactions.${ALICE_UID}`]: "CARE",
    })
  );
  // Unauthenticated cannot react
  await assertFails(
    unauthDb.collection("live_chat_messages").doc("msg_react_1").update({
      [`reactions.${ALICE_UID}`]: "LIKE",
    })
  );
  // Alice removes her own reaction cleanly (leaving Bob's LIKE intact)
  await assertSucceeds(
    aliceDb.collection("live_chat_messages").doc("msg_react_1").update({
      reactions: { [BOB_UID]: "LIKE" },
    })
  );
  // Bob removes his last remaining reaction cleanly too (empty map)
  await assertSucceeds(
    bobDb.collection("live_chat_messages").doc("msg_react_1").update({
      reactions: {},
    })
  );

  // 4. Messenger-style Read Receipts (/live_chat_read_receipts/{userId})
  await assertFails(unauthDb.collection("live_chat_read_receipts").get());
  await assertSucceeds(
    bobDb.collection("live_chat_read_receipts").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob Hasan",
      photoUrl: bobPhoto,
      lastSeenMessageId: "msg_react_1",
      lastSeenMessageMillis: nowMillis,
      seenAt: now,
    })
  );
  // Signed-in Alice can observe read receipts
  await assertSucceeds(aliceDb.collection("live_chat_read_receipts").limit(100).get());
  // Cross-user read receipt write or delete denied
  await assertFails(
    aliceDb.collection("live_chat_read_receipts").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Spoofed",
      lastSeenMessageId: "msg_react_1",
      lastSeenMessageMillis: nowMillis,
      seenAt: now,
    })
  );
  await assertFails(aliceDb.collection("live_chat_read_receipts").doc(BOB_UID).delete());
  // Owner can update and delete their own receipt
  await assertSucceeds(
    bobDb.collection("live_chat_read_receipts").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob Hasan",
      photoUrl: bobPhoto,
      lastSeenMessageId: "msg_react_2",
      lastSeenMessageMillis: nowMillis + 500,
      seenAt: new Date(Date.now() - 400),
    })
  );
  await assertSucceeds(bobDb.collection("live_chat_read_receipts").doc(BOB_UID).delete());
});






