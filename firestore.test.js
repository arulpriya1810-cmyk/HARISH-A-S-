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

function validConversationPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Plan a calm weekend",
    styleId: "balanced",
    lastMessagePreview: "Plan a calm weekend in Kyoto",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validMessagePayload(uid, conversationId, overrides = {}) {
  return {
    userId: uid,
    conversationId,
    role: "user",
    text: "Help me plan a calm weekend itinerary.",
    styleId: "balanced",
    createdAt: new Date(Date.now() - 1000),
    ...overrides,
  };
}

// --- 1. Unauthenticated Denials ---

test("Unauthenticated user cannot read or write conversations or messages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const convRef = unauthDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_1");

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(convRef.get());
  await assertFails(convRef.set(validConversationPayload(ALICE_UID)));
  await assertFails(
    convRef
      .collection("messages")
      .doc("msg_1")
      .set(validMessagePayload(ALICE_UID, "conv_1"))
  );
});

// --- 2. Owner Create, List, Update, Delete & Atomic Batch ---

test("Authenticated owner: valid Kotlin conversation + message payloads and queries succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_1");
  const msg1Ref = convRef.collection("messages").doc("msg_1");
  const msg2Ref = convRef.collection("messages").doc("msg_2");

  // Mirror Kotlin atomic WriteBatch creating conversation + first user message
  const batch = aliceDb.batch();
  batch.set(convRef, validConversationPayload(ALICE_UID));
  batch.set(msg1Ref, validMessagePayload(ALICE_UID, "conv_1"));
  await assertSucceeds(batch.commit());

  // Mirror Kotlin assistant reply + conversation preview update
  const replyBatch = aliceDb.batch();
  replyBatch.set(
    msg2Ref,
    validMessagePayload(ALICE_UID, "conv_1", {
      role: "assistant",
      text: "Here is a calm two-day plan with quiet mornings and garden walks.",
      styleId: "balanced",
    })
  );
  replyBatch.update(convRef, {
    styleId: "balanced",
    lastMessagePreview:
      "Here is a calm two-day plan with quiet mornings and garden walks.",
    updatedAt: new Date(Date.now() - 500),
  });
  await assertSucceeds(replyBatch.commit());

  // Mirror Kotlin style update action
  await assertSucceeds(
    convRef.update({
      styleId: "concise",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Mirror Kotlin ordered list queries
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .orderBy("updatedAt", "desc")
      .get()
  );
  await assertSucceeds(
    convRef.collection("messages").orderBy("createdAt", "asc").get()
  );

  // Delete messages and conversation
  await assertSucceeds(msg1Ref.delete());
  await assertSucceeds(msg2Ref.delete());
  await assertSucceeds(convRef.delete());
});

// --- 3. Cross-User Isolation ---

test("Authenticated user cannot read, list, update, or delete another user's chats", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    const convRef = db
      .collection("users")
      .doc(BOB_UID)
      .collection("conversations")
      .doc("bob_conv");
    await convRef.set(validConversationPayload(BOB_UID));
    await convRef
      .collection("messages")
      .doc("bob_msg")
      .set(validMessagePayload(BOB_UID, "bob_conv"));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobConvRef = aliceDb
    .collection("users")
    .doc(BOB_UID)
    .collection("conversations")
    .doc("bob_conv");

  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("conversations").get()
  );
  await assertFails(bobConvRef.get());
  await assertFails(
    bobConvRef.update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobConvRef.delete());
  await assertFails(bobConvRef.collection("messages").get());
  await assertFails(bobConvRef.collection("messages").doc("bob_msg").delete());
});

// --- 4. Red Team Security Invariants (Ghost Fields, Immutability, Bounds, Future Time) ---

test("Rejects shadow fields, @DocumentId id field, immutable edits, invalid enums, and future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_guard");

  // Reject unexpected @DocumentId 'id' or ghost field on create
  await assertFails(
    convRef.set(validConversationPayload(ALICE_UID, { id: "conv_guard" }))
  );
  await assertFails(
    convRef.set(validConversationPayload(ALICE_UID, { isAdmin: true }))
  );

  // Reject invalid styleId enum
  await assertFails(
    convRef.set(validConversationPayload(ALICE_UID, { styleId: "pirate" }))
  );

  // Reject future timestamp
  await assertFails(
    convRef.set(
      validConversationPayload(ALICE_UID, {
        createdAt: new Date(Date.now() + 60000),
      })
    )
  );

  // Reject oversized title (> 120 chars)
  await assertFails(
    convRef.set(
      validConversationPayload(ALICE_UID, { title: "A".repeat(121) })
    )
  );

  // Create valid conversation first
  await assertSucceeds(convRef.set(validConversationPayload(ALICE_UID)));

  // Reject immutable createdAt mutation
  await assertFails(
    convRef.update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Reject userId spoofing on update
  await assertFails(
    convRef.update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Reject orphaned message whose parent conversation does not exist
  const orphanMsgRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("nonexistent_conv")
    .collection("messages")
    .doc("msg_orphan");
  await assertFails(
    orphanMsgRef.set(validMessagePayload(ALICE_UID, "nonexistent_conv"))
  );

  // Reject message update (messages are immutable)
  const msgRef = convRef.collection("messages").doc("msg_imm");
  await assertSucceeds(
    msgRef.set(validMessagePayload(ALICE_UID, "conv_guard"))
  );
  await assertFails(msgRef.update({ text: "Tampered text" }));

  // Reject invalid role on message
  await assertFails(
    convRef
      .collection("messages")
      .doc("msg_bad_role")
      .set(validMessagePayload(ALICE_UID, "conv_guard", { role: "system" }))
  );
});
