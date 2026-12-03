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

function validConversationPayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Hindi & English Chat",
    language: "AUTO",
    lastMessagePreview: "Namaste! How can I help?",
    messageCount: 1,
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

function validMessagePayload(uid, convId, overrides = {}) {
  const past = new Date(Date.now() - 1000);
  return {
    userId: uid,
    conversationId: convId,
    role: "user",
    text: "Hello Drex AI, explain gravity in Hindi.",
    sequence: 0,
    createdAt: past,
    ...overrides,
  };
}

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

test("Unauthenticated user cannot read or write conversations or messages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .set(validConversationPayload(ALICE_UID))
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .collection("messages")
      .doc("msg_1")
      .set(validMessagePayload(ALICE_UID, "conv_1"))
  );
});

test("Owner can create, list, rename, update metadata, and delete conversations", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_1");

  await assertSucceeds(convRef.set(validConversationPayload(ALICE_UID)));

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .orderBy("updatedAt", "desc")
      .get()
  );

  await assertSucceeds(
    convRef.update({
      title: "Gravity in Hindi",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(
    convRef.update({
      language: "HINDI",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  await assertSucceeds(
    convRef.update({
      lastMessagePreview: "गुरुत्वाकर्षण वह बल है...",
      messageCount: 2,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  await assertSucceeds(convRef.delete());
});

test("Owner can create and list messages under existing conversation and cannot mutate them", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_1");
  const msgRef = convRef.collection("messages").doc("msg_1");

  await assertSucceeds(convRef.set(validConversationPayload(ALICE_UID)));
  await assertSucceeds(msgRef.set(validMessagePayload(ALICE_UID, "conv_1")));
  await assertSucceeds(convRef.collection("messages").orderBy("sequence", "asc").get());
  await assertFails(msgRef.update({ text: "Tampered message" }));
  await assertSucceeds(msgRef.delete());
});

test("Orphan message creation without parent conversation is rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const orphanMsgRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("missing_conv")
    .collection("messages")
    .doc("msg_1");

  await assertFails(
    orphanMsgRef.set(validMessagePayload(ALICE_UID, "missing_conv"))
  );
});

test("Cross-user access is strictly denied for conversations and messages", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("conversations")
      .doc("bob_conv")
      .set(validConversationPayload(BOB_UID));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("conversations")
      .doc("bob_conv")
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
    bobConvRef.update({ title: "Hijacked", updatedAt: new Date(Date.now() - 500) })
  );
  await assertFails(bobConvRef.delete());
  await assertFails(bobConvRef.collection("messages").get());
  await assertFails(bobConvRef.collection("messages").doc("bob_msg").get());
});

test("Validation rejects ghost fields, id field, future timestamps, bad roles, and immutable mutations", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_val");

  await assertFails(
    convRef.set(validConversationPayload(ALICE_UID, { id: "conv_val" }))
  );
  await assertFails(
    convRef.set(validConversationPayload(ALICE_UID, { isAdmin: true }))
  );
  await assertFails(
    convRef.set(
      validConversationPayload(ALICE_UID, {
        createdAt: new Date(Date.now() + 60000),
      })
    )
  );
  await assertFails(
    convRef.set(validConversationPayload(ALICE_UID, { language: "FRENCH" }))
  );

  await assertSucceeds(convRef.set(validConversationPayload(ALICE_UID)));

  await assertFails(
    convRef.update({
      title: "Updated",
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    convRef.update({
      title: "a".repeat(121),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    convRef
      .collection("messages")
      .doc("msg_bad_role")
      .set(validMessagePayload(ALICE_UID, "conv_val", { role: "system" }))
  );
  await assertFails(
    convRef
      .collection("messages")
      .doc("msg_empty")
      .set(validMessagePayload(ALICE_UID, "conv_val", { text: "" }))
  );
});
