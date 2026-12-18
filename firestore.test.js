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
const ADMIN_UID = "admin_789";
const ADMIN_EMAIL = "chandansharma116672@gmail.com";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("admin_config").doc("platform").get());
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .set({
        userId: ALICE_UID,
        title: "Hack",
        moduleId: "chat",
        providerId: "gemini",
        modelId: "gemini-4-hydrogen",
        lastMessagePreview: "hi",
        messageCount: 0,
        totalTokens: 0,
        createdAt: new Date(Date.now() - 1000),
        updatedAt: new Date(Date.now() - 1000),
      })
  );
});

test("Owner can create and update profile, conversation, messages, token_logs, error_logs; @DocumentId id key rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true }).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      preferredTheme: "DARK",
      monthlyTargetTokens: 10000000000,
      dailyTokenLimit: 250000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Partial update succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      preferredTheme: "LIGHT",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Ghost field / shadow update rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Conversation create & rename
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .set({
        userId: ALICE_UID,
        title: "Kotlin Help",
        moduleId: "coding",
        providerId: "gemini",
        modelId: "gemini-4-hydrogen",
        lastMessagePreview: "How to use Flow?",
        messageCount: 1,
        totalTokens: 120,
        createdAt: ts,
        updatedAt: ts,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .update({
        title: "Kotlin Flow Guide",
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject @DocumentId 'id' inside payload
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_2")
      .set({
        id: "conv_2",
        userId: ALICE_UID,
        title: "Bad",
        moduleId: "chat",
        providerId: "gemini",
        modelId: "gemini-4-hydrogen",
        lastMessagePreview: "",
        messageCount: 0,
        totalTokens: 0,
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // Message create (with optional attachment omitted)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .collection("messages")
      .doc("msg_1")
      .set({
        userId: ALICE_UID,
        conversationId: "conv_1",
        role: "USER",
        content: "Explain Kotlin StateFlow",
        providerId: "gemini",
        modelId: "gemini-4-hydrogen",
        inputTokens: 12,
        outputTokens: 0,
        errorFlag: false,
        createdAt: ts,
      })
  );

  // Token log create
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("token_logs")
      .doc("log_1")
      .set({
        userId: ALICE_UID,
        providerId: "gemini",
        modelId: "gemini-4-hydrogen",
        moduleId: "coding",
        inputTokens: 12,
        outputTokens: 108,
        estimatedCostUsd: 0.0,
        dayKey: "2026-12-17",
        monthKey: "2026-12",
        status: "SUCCESS",
        createdAt: ts,
      })
  );

  // Error log create
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("error_logs")
      .doc("err_1")
      .set({
        userId: ALICE_UID,
        providerId: "openai",
        modelId: "gpt-4o-mini",
        errorCode: "NO_API_KEY",
        message: "OpenAI API key not configured",
        createdAt: ts,
      })
  );
});

test("Cross-user isolation: Alice cannot read or write Bob's data, nor escalate to admin", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const ts = new Date(Date.now() - 10000);
    await db.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      email: "bob@example.com",
      preferredTheme: "DARK",
      monthlyTargetTokens: 10000000000,
      dailyTokenLimit: 250000,
      createdAt: ts,
      updatedAt: ts,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true }).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).get());
  await assertFails(aliceDb.collection("users").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("conversations").get());
  await assertFails(aliceDb.collection("admin_config").doc("platform").get());
  await assertFails(
    aliceDb.collection("admins").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      grantedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Email spoofing test: unverified admin email is rejected; verified admin succeeds", async () => {
  const spoofedAdminDb = testEnv
    .authenticatedContext("spoof_1", { email: ADMIN_EMAIL, email_verified: false })
    .firestore();

  await assertFails(spoofedAdminDb.collection("admin_config").doc("platform").get());
  await assertFails(
    spoofedAdminDb.collection("admin_config").doc("platform").set({
      monthlyCapacityTarget: 10000000000,
      globalDailyLimit: 5000000,
      autoFallbackEnabled: true,
      geminiEnabled: true,
      claudeEnabled: true,
      openaiEnabled: true,
      customProviderEnabled: true,
      maintenanceMode: false,
      updatedBy: "spoof_1",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  const realAdminDb = testEnv
    .authenticatedContext(ADMIN_UID, { email: ADMIN_EMAIL, email_verified: true })
    .firestore();

  await assertSucceeds(
    realAdminDb.collection("admin_config").doc("platform").set({
      monthlyCapacityTarget: 10000000000,
      globalDailyLimit: 5000000,
      autoFallbackEnabled: true,
      geminiEnabled: true,
      claudeEnabled: true,
      openaiEnabled: true,
      customProviderEnabled: true,
      maintenanceMode: false,
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(realAdminDb.collection("users").get());
});
