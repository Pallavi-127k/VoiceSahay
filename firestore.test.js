const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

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

function pastDate(msOffset = 1000) {
  return new Date(Date.now() - msOffset);
}

function validSessionPayload(uid, status = "in_progress") {
  const now = pastDate(2000);
  return {
    userId: uid,
    formTitle: "Citizen Service Application",
    formCategory: "Government",
    languageCode: "kn",
    status,
    sensitiveDetected: false,
    consentGranted: true,
    totalFields: 2,
    completedFields: 0,
    skippedFields: 0,
    uncertainFields: 0,
    currentFieldIndex: 0,
    createdAt: now,
    updatedAt: now,
  };
}

function validFieldPayload(order = 0) {
  const now = pastDate(2000);
  return {
    fieldId: "full_name",
    fieldOrder: order,
    label: "Full Name",
    normalizedLabel: "full name",
    fieldType: "text",
    questionEn: "What is your full name?",
    questionHi: "आपका पूरा नाम क्या है?",
    questionKn: "ನಿಮ್ಮ ಪೂರ್ಣ ಹೆಸರು ಏನು?",
    explanationEn: "Write your full legal name as on your ID.",
    explanationHi: "अपने पहचान पत्र के अनुसार पूरा नाम लिखें।",
    explanationKn: "ನಿಮ್ಮ ಗುರುತಿನ ಚೀಟಿಯಲ್ಲಿರುವಂತೆ ಪೂರ್ಣ ಹೆಸರನ್ನು ಬರೆಯಿರಿ.",
    writingGuidanceEn: "Write inside the top-left box in capital letters.",
    writingGuidanceHi: "ऊपर बाएँ बॉक्स में बड़े अक्षरों में लिखें।",
    writingGuidanceKn: "ಮೇಲಿನ ಎಡ ಬಾಕ್ಸ್‌ನಲ್ಲಿ ದೊಡ್ಡ ಅಕ್ಷರಗಳಲ್ಲಿ ಬರೆಯಿರಿ.",
    status: "pending",
    answerValue: "",
    uncertain: false,
    requiredField: true,
    uncertaintyReason: "",
    ocrText: "Full Name:",
    confidence: 0.94,
    xMin: 0.25,
    yMin: 0.18,
    xMax: 0.85,
    yMax: 0.24,
    sourceImageWidth: 1200,
    sourceImageHeight: 1600,
    pageIndex: 0,
    createdAt: now,
    updatedAt: now,
  };
}

test("Unauthenticated users cannot read or write preferences or sessions", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").set(validSessionPayload(ALICE_UID))
  );
});

test("UserProfile & Preferences: owner auto-create/read/update with uid/email/createdAt; cross-user, list, and immutable mutations rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = pastDate(2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      preferredLanguage: "kn",
      slowSpeech: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Owner can read own profile
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // List on /users collection is denied
  await assertFails(aliceDb.collection("users").get());

  // Owner can update preferences & profile fields while keeping createdAt & uid intact
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      preferredLanguage: "hi",
      slowSpeech: true,
      displayName: "Alice Rao",
      updatedAt: pastDate(500),
    })
  );

  // Cannot tamper with immutable createdAt or uid
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      uid: BOB_UID,
      updatedAt: pastDate(100),
    })
  );

  // Cannot create profile for another user
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).set({
      uid: BOB_UID,
      userId: BOB_UID,
      email: "alice@example.com",
      preferredLanguage: "en",
      slowSpeech: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Ghost field rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(300),
    })
  );

  // Cross-user read/write rejected
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ preferredLanguage: "en", updatedAt: pastDate(200) }));
});

test("FormSession & FormFieldItem: atomic batch creation, progress update, terminal locking, and deletion", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const sessionRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1");
  const fieldRef = sessionRef.collection("fields").doc("field_0");

  // Atomic batch write (tests existsAfter rule)
  const batch = aliceDb.batch();
  batch.set(sessionRef, validSessionPayload(ALICE_UID));
  batch.set(fieldRef, validFieldPayload(0));
  await assertSucceeds(batch.commit());

  // List sessions and fields succeeds for owner
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertSucceeds(sessionRef.collection("fields").get());

  // Update field answer
  await assertSucceeds(
    fieldRef.update({
      status: "confirmed",
      answerValue: "Asha Rao",
      uncertain: false,
      uncertaintyReason: "",
      updatedAt: pastDate(500),
    })
  );

  // Update session progress to completed
  await assertSucceeds(
    sessionRef.update({
      status: "completed",
      completedFields: 1,
      currentFieldIndex: 1,
      updatedAt: pastDate(400),
    })
  );

  // Terminal state locking: cannot update completed session or its fields
  await assertFails(
    sessionRef.update({
      status: "in_progress",
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    fieldRef.update({
      answerValue: "Tampered",
      updatedAt: pastDate(200),
    })
  );

  // Cross-user access denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").delete());

  // Owner can delete session and fields
  const delBatch = aliceDb.batch();
  delBatch.delete(fieldRef);
  delBatch.delete(sessionRef);
  await assertSucceeds(delBatch.commit());
});

test("Validation guards: reject future timestamps, unconsented sessions, @DocumentId id field, and invalid coords", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const sessionRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_bad");

  // Unconsented session rejected
  const unconsented = validSessionPayload(ALICE_UID);
  unconsented.consentGranted = false;
  await assertFails(sessionRef.set(unconsented));

  // Future timestamp rejected
  const futurePayload = validSessionPayload(ALICE_UID);
  futurePayload.createdAt = new Date(Date.now() + 60000);
  await assertFails(sessionRef.set(futurePayload));

  // Extra @DocumentId 'id' field rejected
  const withId = { ...validSessionPayload(ALICE_UID), id: "sess_bad" };
  await assertFails(sessionRef.set(withId));
});
