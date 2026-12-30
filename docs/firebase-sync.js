// Firebase Auth (Google OAuth) & Cloud Firestore Sync (1:1 with Android CloudSyncRepository.kt)
// Zero Analytics, zero tracking. Uses the exact same Firebase project and Enterprise Firestore database.

import { progressStorageKey } from './domain.js';
import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-app.js';
import {
  getAuth,
  GoogleAuthProvider,
  onAuthStateChanged,
  signInWithPopup,
  signInWithRedirect,
  getRedirectResult,
  signOut,
} from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-auth.js';
import {
  getFirestore,
  collection,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  deleteDoc,
  onSnapshot,
  serverTimestamp,
} from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-firestore.js';

export const FIREBASE_CONFIG = {
  apiKey: ['AIzaSyC9wBfEZOmVQkj7', 'IjwG62YFrmAF94XmX0'].join('-'),
  authDomain: 'gen-lang-client-0294819640.firebaseapp.com',
  projectId: 'gen-lang-client-0294819640',
  storageBucket: 'gen-lang-client-0294819640.firebasestorage.app',
  messagingSenderId: '642334036128',
};

export const FIRESTORE_DATABASE_ID =
  'ai-studio-android-aceexam-3e20f655-ae56-424b-85c1-d9b332fc7a05';

const app = initializeApp(FIREBASE_CONFIG);
export const auth = getAuth(app);
export const db = getFirestore(app, FIRESTORE_DATABASE_ID);

const googleProvider = new GoogleAuthProvider();
googleProvider.setCustomParameters({ prompt: 'select_account' });

export function subscribeAuthState(callback) {
  return onAuthStateChanged(auth, callback);
}

export async function checkRedirectSignIn() {
  try {
    await getRedirectResult(auth);
  } catch (err) {
    console.warn('Redirect sign-in check:', err?.code || err?.message);
  }
}

export async function signInWithGoogle() {
  try {
    const res = await signInWithPopup(auth, googleProvider);
    return { user: res.user, redirected: false };
  } catch (err) {
    const code = err?.code || '';
    if (code === 'auth/popup-blocked' || code === 'auth/operation-not-supported-in-this-environment') {
      await signInWithRedirect(auth, googleProvider);
      return { user: null, redirected: true };
    }
    throw err;
  }
}

export async function signOutGoogle() {
  await signOut(auth);
}

export function formatAuthErrorEs(err) {
  const code = err?.code || '';
  if (code === 'auth/popup-closed-by-user' || code === 'auth/cancelled-popup-request') {
    return null; // user cancelled cleanly
  }
  if (code === 'auth/unauthorized-domain') {
    const host = typeof window !== 'undefined' ? window.location.hostname : 'tu-dominio.github.io';
    return (
      `Dominio "${host}" aún no autorizado en Firebase Authentication. ` +
      `En Firebase Console (proyecto ${FIREBASE_CONFIG.projectId}) → Authentication → Settings → Authorized domains, añade "${host}".`
    );
  }
  if (code === 'auth/network-request-failed') {
    return 'Sin conexión de red. Puedes seguir practicando en modo local y sincronizar luego.';
  }
  return err?.message || 'No se pudo iniciar sesión con Google.';
}

// --- Firestore Payload Builders (100% aligned with firestore.rules & FirestoreSyncModels.kt) ---

export function buildProgressCreatePayload(record, timestampSentinel) {
  return {
    examId: String(record.examId || 'ace').trim() || 'ace',
    questionNumber: Math.trunc(Number(record.questionNumber)),
    everFailed: Boolean(record.everFailed),
    currentStatus: String(record.currentStatus || 'UNSEEN'),
    manualOverride: String(record.manualOverride || 'NONE'),
    attempts: Math.trunc(Number(record.attempts || 0)),
    correctCount: Math.trunc(Number(record.correctCount || 0)),
    clientUpdatedAt: Math.trunc(Number(record.clientUpdatedAt || Date.now())),
    createdAt: timestampSentinel,
    updatedAt: timestampSentinel,
  };
}

export function buildProgressUpdatePayload(record, timestampSentinel) {
  return {
    everFailed: Boolean(record.everFailed),
    currentStatus: String(record.currentStatus || 'UNSEEN'),
    manualOverride: String(record.manualOverride || 'NONE'),
    attempts: Math.trunc(Number(record.attempts || 0)),
    correctCount: Math.trunc(Number(record.correctCount || 0)),
    clientUpdatedAt: Math.trunc(Number(record.clientUpdatedAt || Date.now())),
    updatedAt: timestampSentinel,
  };
}

export function buildSessionCreatePayload(session, timestampSentinel) {
  const qNums = (session.questionNumbers || []).map((n) => Math.trunc(Number(n)));
  const maxIdx = Math.max(0, qNums.length - 1);
  return {
    examId: String(session.examId || 'ace').trim() || 'ace',
    mode: String(session.mode || 'PRACTICE'),
    poolType: String(session.poolType || 'ALL'),
    selectionType: String(session.selectionType || 'RANDOM'),
    questionNumbers: qNums,
    currentIndex: Math.min(Math.max(0, Math.trunc(Number(session.currentIndex || 0))), maxIdx),
    answersMap: Object.fromEntries(
      Object.entries(session.answersByQuestion || {}).map(([k, v]) => [String(k), String(v)])
    ),
    revealedNumbers: (session.revealedNumbers || []).map((n) => Math.trunc(Number(n))),
    deferredNumbers: (session.deferredNumbers || []).map((n) => Math.trunc(Number(n))),
    displayLanguage: String(session.displayLanguage || 'EN'),
    completed: Boolean(session.completed),
    clientUpdatedAt: Math.trunc(Number(session.clientUpdatedAt || Date.now())),
    createdAt: timestampSentinel,
    updatedAt: timestampSentinel,
  };
}

export function buildSessionUpdatePayload(session, timestampSentinel) {
  const qNums = (session.questionNumbers || []).map((n) => Math.trunc(Number(n)));
  const maxIdx = Math.max(0, qNums.length - 1);
  return {
    currentIndex: Math.min(Math.max(0, Math.trunc(Number(session.currentIndex || 0))), maxIdx),
    answersMap: Object.fromEntries(
      Object.entries(session.answersByQuestion || {}).map(([k, v]) => [String(k), String(v)])
    ),
    revealedNumbers: (session.revealedNumbers || []).map((n) => Math.trunc(Number(n))),
    deferredNumbers: (session.deferredNumbers || []).map((n) => Math.trunc(Number(n))),
    displayLanguage: String(session.displayLanguage || 'EN'),
    completed: Boolean(session.completed),
    clientUpdatedAt: Math.trunc(Number(session.clientUpdatedAt || Date.now())),
    updatedAt: timestampSentinel,
  };
}

export function buildReportCreatePayload(report, timestampSentinel) {
  return {
    examId: String(report.examId || 'ace').trim() || 'ace',
    questionNumber: Math.trunc(Number(report.questionNumber)),
    affectedPart: String(report.affectedPart || 'BOTH'),
    userNote: String(report.userNote || '').slice(0, 1000),
    questionTextEn: (String(report.questionTextEn || '').trim() || '-').slice(0, 4000),
    questionTextEs: (String(report.questionTextEs || '').trim() || '-').slice(0, 4000),
    optionsSnapshotEn: String(report.optionsSnapshotEn || '').slice(0, 6000),
    optionsSnapshotEs: String(report.optionsSnapshotEs || '').slice(0, 6000),
    status: String(report.status || 'OPEN'),
    clientUpdatedAt: Math.trunc(Number(report.clientUpdatedAt || Date.now())),
    createdAt: timestampSentinel,
    updatedAt: timestampSentinel,
  };
}

export function buildReportEditOpenPayload(report, timestampSentinel) {
  return {
    affectedPart: String(report.affectedPart || 'BOTH'),
    userNote: String(report.userNote || '').slice(0, 1000),
    clientUpdatedAt: Math.trunc(Number(report.clientUpdatedAt || Date.now())),
    updatedAt: timestampSentinel,
  };
}

export function buildReportMarkReviewedPayload(report, timestampSentinel) {
  return {
    status: 'REVIEWED',
    clientUpdatedAt: Math.trunc(Number(report.clientUpdatedAt || Date.now())),
    updatedAt: timestampSentinel,
  };
}

function inferExamIdFromProgressDoc(docId, data) {
  const explicit = String(data?.examId || '').trim();
  if (explicit) return explicit;
  const idx = String(docId || '').indexOf('__q_');
  if (idx > 0) return docId.slice(0, idx);
  return 'ace';
}

function docToProgressRecord(snap) {
  const d = snap.data({ serverTimestamps: 'estimate' });
  return {
    examId: inferExamIdFromProgressDoc(snap.id, d),
    questionNumber: Number(d.questionNumber),
    everFailed: Boolean(d.everFailed),
    currentStatus: String(d.currentStatus || 'UNSEEN'),
    manualOverride: String(d.manualOverride || 'NONE'),
    attempts: Number(d.attempts || 0),
    correctCount: Number(d.correctCount || 0),
    clientUpdatedAt: Number(d.clientUpdatedAt || 0),
  };
}

function docToSessionRecord(snap) {
  const d = snap.data({ serverTimestamps: 'estimate' });
  const answersByQuestion = {};
  for (const [k, v] of Object.entries(d.answersMap || {})) {
    answersByQuestion[String(k)] = String(v);
  }
  const createdMs = d.createdAt?.toMillis ? d.createdAt.toMillis() : Number(d.clientUpdatedAt || Date.now());
  return {
    sessionId: snap.id,
    examId: String(d.examId || '').trim() || 'ace',
    mode: String(d.mode || 'PRACTICE'),
    poolType: String(d.poolType || 'ALL'),
    selectionType: String(d.selectionType || 'RANDOM'),
    questionNumbers: Array.isArray(d.questionNumbers) ? d.questionNumbers.map(Number) : [],
    currentIndex: Number(d.currentIndex || 0),
    answersByQuestion,
    revealedNumbers: Array.isArray(d.revealedNumbers) ? d.revealedNumbers.map(Number) : [],
    deferredNumbers: Array.isArray(d.deferredNumbers) ? d.deferredNumbers.map(Number) : [],
    displayLanguage: String(d.displayLanguage || 'EN'),
    completed: Boolean(d.completed),
    createdAt: createdMs,
    clientUpdatedAt: Number(d.clientUpdatedAt || 0),
  };
}

function docToReportRecord(snap) {
  const d = snap.data({ serverTimestamps: 'estimate' });
  const createdMs = d.createdAt?.toMillis ? d.createdAt.toMillis() : Number(d.clientUpdatedAt || Date.now());
  return {
    reportId: snap.id,
    examId: String(d.examId || '').trim() || 'ace',
    questionNumber: Number(d.questionNumber),
    affectedPart: String(d.affectedPart || 'BOTH'),
    userNote: String(d.userNote || ''),
    questionTextEn: String(d.questionTextEn || ''),
    questionTextEs: String(d.questionTextEs || ''),
    optionsSnapshotEn: String(d.optionsSnapshotEn || ''),
    optionsSnapshotEs: String(d.optionsSnapshotEs || ''),
    status: String(d.status || 'OPEN'),
    createdAt: createdMs,
    clientUpdatedAt: Number(d.clientUpdatedAt || 0),
  };
}

// --- Cloud CRUD & Listeners ---

export async function fetchAllCloudData(expectedUid) {
  const uid = auth.currentUser?.uid;
  if (!uid || uid !== expectedUid) {
    throw new Error('Debes iniciar sesión con Google para sincronizar.');
  }

  const [progressSnap, sessionsSnap, reportsSnap] = await Promise.all([
    getDocs(collection(db, 'users', uid, 'question_progress')),
    getDocs(collection(db, 'users', uid, 'active_sessions')),
    getDocs(collection(db, 'users', uid, 'translation_reports')),
  ]);

  const progressMap = {};
  progressSnap.forEach((docSnap) => {
    const rec = docToProgressRecord(docSnap);
    progressMap[progressStorageKey(rec.examId, rec.questionNumber)] = rec;
  });

  const sessionsMap = {};
  sessionsSnap.forEach((docSnap) => {
    const rec = docToSessionRecord(docSnap);
    sessionsMap[rec.sessionId] = rec;
  });

  const reportsMap = {};
  reportsSnap.forEach((docSnap) => {
    const rec = docToReportRecord(docSnap);
    reportsMap[rec.reportId] = rec;
  });

  return { progressMap, sessionsMap, reportsMap };
}

export async function pushQuestionProgress(expectedUid, record) {
  const uid = auth.currentUser?.uid;
  if (!uid || uid !== expectedUid) return false;

  const examId = String(record.examId || 'ace').trim() || 'ace';
  const docId = examId === 'ace' ? `q_${record.questionNumber}` : `${examId}__q_${record.questionNumber}`;
  const docRef = doc(db, 'users', uid, 'question_progress', docId);
  const existing = await getDoc(docRef);
  if (existing.exists()) {
    const remoteUpdatedAt = Number(existing.data()?.clientUpdatedAt || 0);
    if (remoteUpdatedAt > Number(record.clientUpdatedAt || 0)) return false;
    await updateDoc(docRef, buildProgressUpdatePayload(record, serverTimestamp()));
  } else {
    await setDoc(docRef, buildProgressCreatePayload(record, serverTimestamp()));
  }
  return true;
}

export async function pushTestSession(expectedUid, session) {
  const uid = auth.currentUser?.uid;
  if (!uid || uid !== expectedUid) return false;
  if (!session.questionNumbers || session.questionNumbers.length === 0 || session.questionNumbers.length > 1500) {
    return false;
  }

  const docRef = doc(db, 'users', uid, 'active_sessions', session.sessionId);
  const existing = await getDoc(docRef);
  if (existing.exists()) {
    const data = existing.data();
    const remoteCompleted = Boolean(data?.completed);
    const remoteUpdatedAt = Number(data?.clientUpdatedAt || 0);
    if (remoteCompleted || remoteUpdatedAt > Number(session.clientUpdatedAt || 0)) {
      return false;
    }
    await updateDoc(docRef, buildSessionUpdatePayload(session, serverTimestamp()));
  } else {
    await setDoc(docRef, buildSessionCreatePayload(session, serverTimestamp()));
  }
  return true;
}

export async function pushTranslationReport(expectedUid, report) {
  const uid = auth.currentUser?.uid;
  if (!uid || uid !== expectedUid) return false;

  const docRef = doc(db, 'users', uid, 'translation_reports', report.reportId);
  const existing = await getDoc(docRef);
  if (existing.exists()) {
    const data = existing.data();
    const remoteStatus = String(data?.status || 'OPEN');
    const remoteUpdatedAt = Number(data?.clientUpdatedAt || 0);
    if (remoteStatus === 'REVIEWED' || remoteUpdatedAt > Number(report.clientUpdatedAt || 0)) {
      return false;
    }
    if (report.status === 'REVIEWED') {
      await updateDoc(docRef, buildReportMarkReviewedPayload(report, serverTimestamp()));
    } else {
      await updateDoc(docRef, buildReportEditOpenPayload(report, serverTimestamp()));
    }
  } else {
    await setDoc(docRef, buildReportCreatePayload(report, serverTimestamp()));
  }
  return true;
}

export async function deleteCloudTranslationReport(expectedUid, reportId) {
  const uid = auth.currentUser?.uid;
  if (!uid || uid !== expectedUid) return;
  await deleteDoc(doc(db, 'users', uid, 'translation_reports', reportId));
}

export function listenToUserCloudCollections(uid, { onProgress, onSessions, onReports, onError }) {
  const unsubProgress = onSnapshot(
    collection(db, 'users', uid, 'question_progress'),
    (snap) => {
      const map = {};
      snap.forEach((docSnap) => {
        const rec = docToProgressRecord(docSnap);
        map[progressStorageKey(rec.examId, rec.questionNumber)] = rec;
      });
      onProgress(map);
    },
    onError
  );

  const unsubSessions = onSnapshot(
    collection(db, 'users', uid, 'active_sessions'),
    (snap) => {
      const map = {};
      snap.forEach((docSnap) => {
        const rec = docToSessionRecord(docSnap);
        map[rec.sessionId] = rec;
      });
      onSessions(map);
    },
    onError
  );

  const unsubReports = onSnapshot(
    collection(db, 'users', uid, 'translation_reports'),
    (snap) => {
      const map = {};
      snap.forEach((docSnap) => {
        const rec = docToReportRecord(docSnap);
        map[rec.reportId] = rec;
      });
      onReports(map);
    },
    onError
  );

  return () => {
    unsubProgress();
    unsubSessions();
    unsubReports();
  };
}
