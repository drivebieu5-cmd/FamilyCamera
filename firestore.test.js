const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_owner_123";
const BOB_UID = "bob_stranger_456";
const CAM_ID = "cam_mi11lite_01";
const VIEWER_ID = "viewer_pixel_01";
const SESSION_ID = `${CAM_ID}__${VIEWER_ID}`;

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

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

test("Unauthenticated user cannot read or write any Family Camera data", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/devices`).get());
  await assertFails(
    unauthDb.doc(`users/${ALICE_UID}/devices/${CAM_ID}`).set({
      userId: ALICE_UID,
      deviceName: "Xiaomi Mi 11 Lite",
      role: "CAMERA",
      online: true,
      authorized: true,
      pairingCode: "AB12CD",
      facing: "BACK",
      quality: "MEDIUM",
      audioEnabled: false,
      lastSeenAt: pastDate(),
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/access_logs`).get());
});

test("Stranger account cannot access or hijack owner's camera, signaling, or logs", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.doc(`users/${ALICE_UID}/devices/${CAM_ID}`).set({
      userId: ALICE_UID,
      deviceName: "Xiaomi Mi 11 Lite",
      role: "CAMERA",
      online: true,
      authorized: true,
      pairingCode: "AB12CD",
      facing: "BACK",
      quality: "MEDIUM",
      audioEnabled: false,
      lastSeenAt: pastDate(),
      createdAt: pastDate(),
      updatedAt: pastDate(),
    });
    await db.doc(`users/${ALICE_UID}/signaling/${SESSION_ID}`).set({
      userId: ALICE_UID,
      cameraDeviceId: CAM_ID,
      viewerDeviceId: VIEWER_ID,
      viewerName: "Phone",
      status: "WAITING",
      requestedFacing: "BACK",
      requestedQuality: "MEDIUM",
      requestedAudio: false,
      createdAt: pastDate(),
      updatedAt: pastDate(),
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.doc(`users/${ALICE_UID}/devices/${CAM_ID}`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/devices`).get());
  await assertFails(bobDb.doc(`users/${ALICE_UID}/signaling/${SESSION_ID}`).get());
  await assertFails(
    bobDb.doc(`users/${ALICE_UID}/signaling/${SESSION_ID}`).update({
      status: "ENDED",
      updatedAt: pastDate(1000),
    })
  );
  await assertFails(bobDb.collection(`users/${ALICE_UID}/access_logs`).get());
});

test("Owner can register camera, update status, switch facing, and reject ghost/future fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const deviceRef = aliceDb.doc(`users/${ALICE_UID}/devices/${CAM_ID}`);
  const t0 = pastDate(10000);

  await assertSucceeds(
    deviceRef.set({
      userId: ALICE_UID,
      deviceName: "Xiaomi Mi 11 Lite",
      role: "CAMERA",
      online: true,
      authorized: true,
      pairingCode: "FAM824",
      facing: "BACK",
      quality: "MEDIUM",
      audioEnabled: false,
      batteryPercent: 86,
      charging: true,
      lastSeenAt: t0,
      createdAt: t0,
      updatedAt: t0,
    })
  );

  // Valid partial update preserving createdAt and userId
  await assertSucceeds(
    deviceRef.update({
      facing: "FRONT",
      quality: "HIGH",
      online: true,
      lastSeenAt: pastDate(1000),
      updatedAt: pastDate(1000),
    })
  );

  // Reject ghost field (shadow update attack)
  await assertFails(
    deviceRef.update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );

  // Reject future timestamp
  await assertFails(
    deviceRef.update({
      updatedAt: new Date(Date.now() + 120000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    deviceRef.update({
      createdAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );
});

test("Owner can run WebRTC signaling handshake, trickle ICE, and access logs", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const t0 = pastDate(10000);

  // Signaling session create
  const sessionRef = aliceDb.doc(`users/${ALICE_UID}/signaling/${SESSION_ID}`);
  await assertSucceeds(
    sessionRef.set({
      userId: ALICE_UID,
      cameraDeviceId: CAM_ID,
      viewerDeviceId: VIEWER_ID,
      viewerName: "Samsung Viewer",
      status: "WAITING",
      requestedFacing: "BACK",
      requestedQuality: "MEDIUM",
      requestedAudio: false,
      createdAt: t0,
      updatedAt: t0,
    })
  );

  // Offer SDP update
  await assertSucceeds(
    sessionRef.update({
      status: "OFFERING",
      offerSdp: "v=0\r\no=- 123 2 IN IP4 127.0.0.1\r\n",
      updatedAt: pastDate(2000),
    })
  );

  // ICE candidate create (immutable)
  const candRef = aliceDb.doc(
    `users/${ALICE_UID}/signaling/${SESSION_ID}/candidates/cand_01`
  );
  await assertSucceeds(
    candRef.set({
      userId: ALICE_UID,
      senderRole: "CAMERA",
      sdpMid: "0",
      sdpMLineIndex: 0,
      candidate: "candidate:1 1 udp 2122260223 192.168.1.10 54321 typ host",
      createdAt: pastDate(1500),
    })
  );
  await assertFails(
    candRef.update({
      candidate: "tampered",
    })
  );

  // Access log create (immutable)
  const logRef = aliceDb.doc(`users/${ALICE_UID}/access_logs/log_01`);
  await assertSucceeds(
    logRef.set({
      userId: ALICE_UID,
      cameraDeviceId: CAM_ID,
      cameraName: "Xiaomi Mi 11 Lite",
      viewerDeviceId: VIEWER_ID,
      viewerName: "Samsung Viewer",
      eventType: "VIEW_STARTED",
      detail: "Bắt đầu xem trực tiếp qua WebRTC",
      createdAt: pastDate(1000),
    })
  );
  await assertFails(
    logRef.update({
      detail: "tampered",
    })
  );

  // List queries match repository code
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/devices`).get());
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/signaling`).get()
  );
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/access_logs`)
      .orderBy("createdAt", "desc")
      .limit(50)
      .get()
  );
});
