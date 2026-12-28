import {
  AffectedTranslationPart,
  buildQuestionBank,
  buildTranslationExportJson,
  computeAutomaticOutcomeRecord,
  computeManualOverrideRecord,
  DisplayLanguage,
  effectiveStatus,
  isInFailedPool,
  isSelectionCorrect,
  isUnanswered,
  ManualOverride,
  mergeProgressMaps,
  mergeReportsMaps,
  mergeSessionsMaps,
  normalizeSelection,
  PART_LABELS_ES,
  POOL_LABELS_ES,
  PoolType,
  QuestionOutcomeStatus,
  SelectionType,
  selectionToSet,
  TEST_MODE_META,
  TestMode,
  TranslationReportStatus,
} from './domain.js';

import {
  checkRedirectSignIn,
  deleteCloudTranslationReport,
  fetchAllCloudData,
  formatAuthErrorEs,
  listenToUserCloudCollections,
  pushQuestionProgress,
  pushTestSession,
  pushTranslationReport,
  signInWithGoogle,
  signOutGoogle,
  subscribeAuthState,
} from './firebase-sync.js';

const STORAGE_KEYS = {
  PROGRESS: 'ace_exam_progress_v1',
  SESSIONS: 'ace_exam_sessions_v1',
  REPORTS: 'ace_exam_reports_v1',
  THEME: 'ace_exam_theme_v1',
};

const appEl = document.getElementById('app');
const modalRoot = document.getElementById('modal-root');
const toastRoot = document.getElementById('toast-root');

const state = {
  isLoading: true,
  loadError: null,
  bank: null,

  // Local + synced store
  progressByQuestion: loadJsonStorage(STORAGE_KEYS.PROGRESS, {}),
  sessionsById: loadJsonStorage(STORAGE_KEYS.SESSIONS, {}),
  reportsById: loadJsonStorage(STORAGE_KEYS.REPORTS, {}),

  // Auth & Sync
  currentUser: null,
  syncStatus: { kind: 'idle', summary: '', timestamp: 0, error: '' },
  unsubscribeCloud: null,

  // Navigation & Screen State
  route: 'home', // 'home' | 'config' | 'test' | 'summary' | 'translations'
  activeSessionId: null,

  // Config Screen State
  config: {
    selectedPool: PoolType.ALL,
    previousPoolBeforeUnanswered: PoolType.ALL,
    selectedStrategy: SelectionType.RANDOM,
    selectedMode: TestMode.PRACTICE,
    presetCount: 25,
    useCustomCount: false,
    customCountText: '15',
    shuffleAllQuestions: false,
    error: null,
  },

  // Summary Screen State
  summaryFilter: 'ALL', // 'ALL' | 'FAILED' | 'CORRECT' | 'MANUAL'
  expandedSummaryQuestions: {},

  // Registry Screen State
  registryFilter: 'ALL', // 'ALL' | 'OPEN' | 'REVIEWED'

  // Active Modal ('sync' | 'excluded' | 'grid' | 'finish' | 'report' | null)
  modal: null,
  modalPayload: null,
  authLoading: false,
  authError: null,

  theme: localStorage.getItem(STORAGE_KEYS.THEME) || 'auto',
};

applyTheme(state.theme);

// --- SVG Icons (Crisp Material Outlined style) ---
const ICONS = {
  translate: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m5 8 6 6"/><path d="m4 14 6-6 2-3"/><path d="M2 5h12"/><path d="M7 2h1"/><path d="m22 22-5-10-5 10"/><path d="M14 18h6"/></svg>`,
  cloudDone: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/><path d="m9 15 2 2 4-4"/></svg>`,
  cloudOff: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m2 2 20 20"/><path d="M5.782 5.782A7 7 0 0 0 9 19h8.5a4.5 4.5 0 0 0 1.307-.193"/><path d="M21.532 16.5A4.5 4.5 0 0 0 17.5 10h-1.79A7.008 7.008 0 0 0 10 5.07"/></svg>`,
  tune: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="21" x2="14" y1="4" y2="4"/><line x1="10" x2="3" y1="4" y2="4"/><line x1="21" x2="12" y1="12" y2="12"/><line x1="8" x2="3" y1="12" y2="12"/><line x1="21" x2="16" y1="20" y2="20"/><line x1="12" x2="3" y1="20" y2="20"/><line x1="14" x2="14" y1="2" y2="6"/><line x1="8" x2="8" y1="10" y2="14"/><line x1="16" x2="16" y1="18" y2="22"/></svg>`,
  shuffle: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2 18h1.4c1.3 0 2.5-.6 3.3-1.7l6.1-8.6c.7-1.1 2-1.7 3.3-1.7H22"/><path d="m18 2 4 4-4 4"/><path d="M2 6h1.9c1.5 0 2.9.9 3.6 2.2"/><path d="M22 18h-5.9c-1.3 0-2.6-.7-3.3-1.8l-.5-.8"/><path d="m18 14 4 4-4 4"/></svg>`,
  allInclusive: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18.178 8c5.096 0 5.096 8 0 8-5.095 0-7.133-8-12.739-8-4.585 0-4.585 8 0 8 5.606 0 7.644-8 12.74-8z"/></svg>`,
  errorOutline: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><line x1="12" x2="12" y1="8" y2="12"/><line x1="12" x2="12.01" y1="16" y2="16"/></svg>`,
  unanswered: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"/></svg>`,
  arrowForward: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12h14"/><path d="m12 5 7 7-7 7"/></svg>`,
  arrowBack: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m12 19-7-7 7-7"/><path d="M19 12H5"/></svg>`,
  play: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polygon points="6 3 20 12 6 21 6 3"/></svg>`,
  info: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M12 16v-4"/><path d="M12 8h.01"/></svg>`,
  close: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18 6 6 18"/><path d="m6 6 12 12"/></svg>`,
  flag: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 15s1-1 4-1 5 2 8 2 4-1 4-1V3s-1 1-4 1-5-2-8-2-4 1-4 1z"/><line x1="4" x2="4" y1="22" y2="15"/></svg>`,
  apps: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="7" height="7" x="3" y="3" rx="1"/><rect width="7" height="7" x="14" y="3" rx="1"/><rect width="7" height="7" x="14" y="14" rx="1"/><rect width="7" height="7" x="3" y="14" rx="1"/></svg>`,
  check: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg>`,
  checkCircle: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><path d="m9 11 3 3L22 4"/></svg>`,
  groups: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/></svg>`,
  lock: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="18" height="11" x="3" y="11" rx="2" ry="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg>`,
  sync: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/><path d="M3 3v5h5"/><path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16"/><path d="M16 16h5v5"/></svg>`,
  download: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" x2="12" y1="15" y2="3"/></svg>`,
  edit: `<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 20h9"/><path d="M16.5 3.5a2.12 2.12 0 0 1 3 3L7 19l-4 1 1-4Z"/></svg>`,
  trash: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 6h18"/><path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6"/><path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2"/></svg>`,
  home: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>`,
  sunMoon: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg>`,
};

function loadJsonStorage(key, fallback) {
  try {
    const raw = localStorage.getItem(key);
    return raw ? JSON.parse(raw) : fallback;
  } catch {
    return fallback;
  }
}

function saveStorage() {
  try {
    localStorage.setItem(STORAGE_KEYS.PROGRESS, JSON.stringify(state.progressByQuestion));
    localStorage.setItem(STORAGE_KEYS.SESSIONS, JSON.stringify(state.sessionsById));
    localStorage.setItem(STORAGE_KEYS.REPORTS, JSON.stringify(state.reportsById));
  } catch (err) {
    console.warn('localStorage write failed:', err);
  }
}

function applyTheme(theme) {
  if (theme === 'dark' || theme === 'light') {
    document.documentElement.setAttribute('data-theme', theme);
  } else {
    document.documentElement.removeAttribute('data-theme');
  }
}

function toggleTheme() {
  const isCurrentlyDark =
    state.theme === 'dark' ||
    (state.theme === 'auto' && window.matchMedia?.('(prefers-color-scheme: dark)').matches);
  state.theme = isCurrentlyDark ? 'light' : 'dark';
  localStorage.setItem(STORAGE_KEYS.THEME, state.theme);
  applyTheme(state.theme);
  render();
}

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function showToast(message) {
  const div = document.createElement('div');
  div.className = 'toast';
  div.textContent = message;
  toastRoot.appendChild(div);
  setTimeout(() => {
    div.remove();
  }, 3200);
}

function generateId(prefix, len) {
  const bytes = new Uint8Array(Math.ceil(len / 2));
  crypto.getRandomValues(bytes);
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('').slice(0, len);
  return `${prefix}_${hex}`;
}

function getLatestActiveSession() {
  const incomplete = Object.values(state.sessionsById).filter((s) => !s.completed);
  incomplete.sort((a, b) => Number(b.clientUpdatedAt || 0) - Number(a.clientUpdatedAt || 0));
  return incomplete[0] || null;
}

function getComputedMetrics() {
  const eligible = state.bank?.eligibleQuestions || [];
  let failedCount = 0;
  let masteredCount = 0;
  let unansweredCount = 0;

  for (const q of eligible) {
    const p = state.progressByQuestion[String(q.number)] || null;
    if (isInFailedPool(p)) failedCount++;
    if (effectiveStatus(p) === QuestionOutcomeStatus.CORRECT) masteredCount++;
    if (isUnanswered(p)) unansweredCount++;
  }

  const openReportsCount = Object.values(state.reportsById).filter(
    (r) => r.status !== TranslationReportStatus.REVIEWED
  ).length;

  return {
    eligibleCount: eligible.length,
    failedCount,
    masteredCount,
    unansweredCount,
    openReportsCount,
  };
}

// --- Sync Logic ---

async function syncWithCloud() {
  const uid = state.currentUser?.uid;
  if (!uid) return;
  state.syncStatus = { kind: 'syncing', summary: '', timestamp: 0, error: '' };
  renderModalOnlyIfOpen();

  try {
    const remote = await fetchAllCloudData(uid);
    const pMerge = mergeProgressMaps(state.progressByQuestion, remote.progressMap);
    const sMerge = mergeSessionsMaps(state.sessionsById, remote.sessionsMap);
    const rMerge = mergeReportsMaps(state.reportsById, remote.reportsMap);

    state.progressByQuestion = pMerge.merged;
    state.sessionsById = sMerge.merged;
    state.reportsById = rMerge.merged;
    saveStorage();

    let pushedCount = 0;
    for (const rec of pMerge.toPush) {
      if (await pushQuestionProgress(uid, rec)) pushedCount++;
    }
    for (const sess of sMerge.toPush) {
      if (await pushTestSession(uid, sess)) pushedCount++;
    }
    for (const rep of rMerge.toPush) {
      if (await pushTranslationReport(uid, rep)) pushedCount++;
    }

    const pulledCount = pMerge.pulledCount + sMerge.pulledCount + rMerge.pulledCount;
    const summary = `Sincronización al día (${pulledCount} recibidos, ${pushedCount} enviados)`;
    state.syncStatus = { kind: 'synced', summary, timestamp: Date.now(), error: '' };
    render();
  } catch (err) {
    console.error('Sync failed:', err);
    state.syncStatus = {
      kind: 'error',
      summary: '',
      timestamp: 0,
      error: err?.message || 'Error al sincronizar con la nube.',
    };
    render();
  }
}

function attachCloudListeners(uid) {
  detachCloudListeners();
  state.unsubscribeCloud = listenToUserCloudCollections(uid, {
    onProgress(remoteMap) {
      const { merged } = mergeProgressMaps(state.progressByQuestion, remoteMap);
      state.progressByQuestion = merged;
      saveStorage();
      render();
    },
    onSessions(remoteMap) {
      const { merged } = mergeSessionsMaps(state.sessionsById, remoteMap);
      state.sessionsById = merged;
      saveStorage();
      render();
    },
    onReports(remoteMap) {
      const { merged } = mergeReportsMaps(state.reportsById, remoteMap);
      state.reportsById = merged;
      saveStorage();
      render();
    },
    onError(err) {
      console.warn('Firestore snapshot listener warning:', err?.message);
    },
  });
}

function detachCloudListeners() {
  if (typeof state.unsubscribeCloud === 'function') {
    state.unsubscribeCloud();
  }
  state.unsubscribeCloud = null;
}

function pushProgressInBackground(record) {
  const uid = state.currentUser?.uid;
  if (!uid) return;
  pushQuestionProgress(uid, record).catch((err) => console.warn('Push progress failed:', err));
}

function pushSessionInBackground(session) {
  const uid = state.currentUser?.uid;
  if (!uid) return;
  pushTestSession(uid, session).catch((err) => console.warn('Push session failed:', err));
}

function pushReportInBackground(report) {
  const uid = state.currentUser?.uid;
  if (!uid) return;
  pushTranslationReport(uid, report).catch((err) => console.warn('Push report failed:', err));
}

// --- Domain Mutations ---

function openConfigurator(presetPool = null, presetRandom = null) {
  state.config.error = null;
  if (presetPool !== null) {
    state.config.selectedPool = presetPool;
    state.config.previousPoolBeforeUnanswered =
      presetPool === PoolType.UNANSWERED_ONLY ? PoolType.ALL : presetPool;
  } else {
    state.config.selectedPool = PoolType.ALL;
    state.config.previousPoolBeforeUnanswered = PoolType.ALL;
  }
  if (presetRandom !== null) {
    state.config.selectedStrategy = presetRandom ? SelectionType.RANDOM : SelectionType.ALL_QUESTIONS;
  } else {
    state.config.selectedStrategy = SelectionType.RANDOM;
  }
  state.route = 'config';
  render({ scrollTop: true });
}

function shuffleArray(arr) {
  const copy = [...arr];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

function createAndStartTest() {
  if (!state.bank) return;
  const { selectedPool, selectedStrategy, selectedMode, useCustomCount, customCountText, presetCount, shuffleAllQuestions } = state.config;
  const eligible = state.bank.eligibleQuestions;

  let candidatePool = [];
  if (selectedPool === PoolType.ALL) {
    candidatePool = eligible;
  } else if (selectedPool === PoolType.FAILED_ONLY) {
    candidatePool = eligible.filter((q) => isInFailedPool(state.progressByQuestion[String(q.number)]));
  } else if (selectedPool === PoolType.UNANSWERED_ONLY) {
    candidatePool = eligible.filter((q) => isUnanswered(state.progressByQuestion[String(q.number)]));
  }

  if (candidatePool.length === 0) {
    state.config.error =
      selectedPool === PoolType.FAILED_ONLY
        ? 'No hay preguntas falladas en tu historial todavía.'
        : selectedPool === PoolType.UNANSWERED_ONLY
          ? 'Ya has contestado todas las preguntas del banco (OK o KO).'
          : 'No hay preguntas disponibles.';
    render();
    return;
  }

  const parsedCustom = Math.max(1, parseInt(customCountText, 10) || 1);
  const requestedCount = useCustomCount ? parsedCustom : presetCount;

  const selectedQuestions =
    selectedStrategy === SelectionType.RANDOM
      ? shuffleArray(candidatePool).slice(0, Math.min(requestedCount, candidatePool.length))
      : shuffleAllQuestions
        ? shuffleArray(candidatePool)
        : candidatePool;

  const now = Date.now();
  // Close older incomplete sessions locally & remotely so mobile/PC always agree on the active session
  for (const sess of Object.values(state.sessionsById)) {
    if (!sess.completed) {
      const closed = { ...sess, completed: true, clientUpdatedAt: now };
      state.sessionsById[sess.sessionId] = closed;
      pushSessionInBackground(closed);
    }
  }

  const sessionId = generateId('sess', 16);
  const newSession = {
    sessionId,
    mode: selectedMode,
    poolType: selectedPool,
    selectionType: selectedStrategy,
    questionNumbers: selectedQuestions.map((q) => q.number),
    currentIndex: 0,
    answersByQuestion: {},
    revealedNumbers: [],
    displayLanguage: DisplayLanguage.EN,
    completed: false,
    createdAt: now,
    clientUpdatedAt: now,
  };

  state.sessionsById[sessionId] = newSession;
  saveStorage();
  pushSessionInBackground(newSession);

  state.activeSessionId = sessionId;
  state.route = 'test';
  state.config.error = null;
  render({ scrollTop: true });
}

function toggleOption(question, optionKey) {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || session.completed) return;
  if (session.mode === TestMode.PRACTICE && session.revealedNumbers.includes(question.number)) {
    return;
  }

  const currentSet = selectionToSet(session.answersByQuestion[String(question.number)]);
  const cleanKey = String(optionKey).trim().toUpperCase();
  const nextAnswers = { ...session.answersByQuestion };

  if (!question.isMultiSelect) {
    if (currentSet.has(cleanKey)) {
      delete nextAnswers[String(question.number)];
    } else {
      nextAnswers[String(question.number)] = cleanKey;
    }
  } else {
    if (currentSet.has(cleanKey)) {
      currentSet.delete(cleanKey);
    } else {
      if (currentSet.size >= question.requiredSelectionCount) {
        showToast(
          `Esta pregunta requiere ${question.requiredSelectionCount} opciones. Desmarca una primero.`
        );
        return;
      }
      currentSet.add(cleanKey);
    }
    const normalized = normalizeSelection(currentSet);
    if (!normalized) {
      delete nextAnswers[String(question.number)];
    } else {
      nextAnswers[String(question.number)] = normalized;
    }
  }

  const updated = {
    ...session,
    answersByQuestion: nextAnswers,
    clientUpdatedAt: Date.now(),
  };
  state.sessionsById[session.sessionId] = updated;
  saveStorage();
  pushSessionInBackground(updated);
  render();
}

function setSessionLanguage(language) {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || session.displayLanguage === language) return;
  const updated = {
    ...session,
    displayLanguage: language,
    clientUpdatedAt: Date.now(),
  };
  state.sessionsById[session.sessionId] = updated;
  saveStorage();
  if (!updated.completed) {
    pushSessionInBackground(updated);
  }
  render();
}

function goToQuestionIndex(index) {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || !session.questionNumbers.length) return;
  const clamped = Math.max(0, Math.min(index, session.questionNumbers.length - 1));
  if (session.currentIndex === clamped) return;
  const updated = {
    ...session,
    currentIndex: clamped,
    clientUpdatedAt: Date.now(),
  };
  state.sessionsById[session.sessionId] = updated;
  saveStorage();
  if (!updated.completed) {
    pushSessionInBackground(updated);
  }
  render({ scrollTop: true });
}

function checkPracticeAnswer(questionNumber) {
  const session = state.sessionsById[state.activeSessionId];
  const question = state.bank?.questionsByNumber.get(questionNumber);
  if (!session || !question) return;

  const now = Date.now();
  const revealedSet = new Set(session.revealedNumbers || []);
  const alreadyRevealed = revealedSet.has(questionNumber);
  revealedSet.add(questionNumber);

  const updatedSession = {
    ...session,
    revealedNumbers: Array.from(revealedSet).sort((a, b) => a - b),
    clientUpdatedAt: now,
  };
  state.sessionsById[session.sessionId] = updatedSession;
  if (!updatedSession.completed) {
    pushSessionInBackground(updatedSession);
  }

  if (!alreadyRevealed) {
    const selected = session.answersByQuestion[String(questionNumber)];
    const isCorrect = isSelectionCorrect(question, selected);
    const existing = state.progressByQuestion[String(questionNumber)] || null;
    const updatedProgress = computeAutomaticOutcomeRecord(questionNumber, existing, isCorrect, now);
    state.progressByQuestion[String(questionNumber)] = updatedProgress;
    pushProgressInBackground(updatedProgress);
  }

  saveStorage();
  render();
}

function completeCurrentSession() {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || session.completed) return;

  const now = Date.now();
  const revealedSet = new Set(session.revealedNumbers || []);

  if (state.bank) {
    for (const qNum of session.questionNumbers) {
      if (revealedSet.has(qNum)) continue;
      const question = state.bank.questionsByNumber.get(qNum);
      if (!question) continue;
      const selected = session.answersByQuestion[String(qNum)];
      if (!selected) continue;
      const isCorrect = isSelectionCorrect(question, selected);
      const existing = state.progressByQuestion[String(qNum)] || null;
      const updatedProgress = computeAutomaticOutcomeRecord(qNum, existing, isCorrect, now);
      state.progressByQuestion[String(qNum)] = updatedProgress;
      pushProgressInBackground(updatedProgress);
    }
  }

  const completedSession = {
    ...session,
    completed: true,
    clientUpdatedAt: now,
  };
  state.sessionsById[session.sessionId] = completedSession;
  saveStorage();
  pushSessionInBackground(completedSession);

  state.summaryFilter = 'ALL';
  state.expandedSummaryQuestions = {};
  state.route = 'summary';
  state.modal = null;
  render({ scrollTop: true });
}

function applyManualOverride(questionNumber, override) {
  const now = Date.now();
  const existing = state.progressByQuestion[String(questionNumber)] || null;
  const updated = computeManualOverrideRecord(questionNumber, existing, override, now);
  state.progressByQuestion[String(questionNumber)] = updated;
  saveStorage();
  pushProgressInBackground(updated);

  showToast(
    override === ManualOverride.FORCED_FAILED
      ? `Pregunta #${questionNumber} añadida a tu lista de falladas.`
      : `Pregunta #${questionNumber} marcada como correcta.`
  );
  render();
}

function saveTranslationReport(question, affectedPart, userNote, editingReportId = null) {
  const now = Date.now();
  if (editingReportId) {
    const existing = state.reportsById[editingReportId];
    if (!existing || existing.status === TranslationReportStatus.REVIEWED) return;
    const updated = {
      ...existing,
      affectedPart,
      userNote: userNote.trim().slice(0, 1000),
      clientUpdatedAt: now,
    };
    state.reportsById[editingReportId] = updated;
    saveStorage();
    pushReportInBackground(updated);
    showToast(`Reporte #${existing.questionNumber} actualizado.`);
  } else {
    const reportId = generateId(`tr_${question.number}`, 10);
    const optionsEn = question.choices.map((c) => `${c.key}: ${c.textEn}`).join('\n');
    const optionsEs = question.choices.map((c) => `${c.key}: ${c.textEs}`).join('\n');
    const entity = {
      reportId,
      questionNumber: question.number,
      affectedPart,
      userNote: userNote.trim().slice(0, 1000),
      questionTextEn: question.textEn.slice(0, 4000),
      questionTextEs: question.textEs.slice(0, 4000),
      optionsSnapshotEn: optionsEn.slice(0, 6000),
      optionsSnapshotEs: optionsEs.slice(0, 6000),
      status: TranslationReportStatus.OPEN,
      createdAt: now,
      clientUpdatedAt: now,
    };
    state.reportsById[reportId] = entity;
    saveStorage();
    pushReportInBackground(entity);
    showToast(`Error de traducción guardado en el registro (#${question.number}).`);
  }
  state.modal = null;
  state.modalPayload = null;
  render();
}

function markReportReviewed(reportId) {
  const existing = state.reportsById[reportId];
  if (!existing || existing.status === TranslationReportStatus.REVIEWED) return;
  const updated = {
    ...existing,
    status: TranslationReportStatus.REVIEWED,
    clientUpdatedAt: Date.now(),
  };
  state.reportsById[reportId] = updated;
  saveStorage();
  pushReportInBackground(updated);
  render();
}

function deleteReport(reportId) {
  delete state.reportsById[reportId];
  saveStorage();
  const uid = state.currentUser?.uid;
  if (uid) {
    deleteCloudTranslationReport(uid, reportId).catch((err) => console.warn('Delete report failed:', err));
  }
  render();
}

// --- Rendering Helpers ---

function renderLanguageToggle(selectedLanguage) {
  return `
    <div class="lang-pill" role="group" aria-label="Idioma de la pregunta">
      <button type="button" class="lang-pill-btn ${selectedLanguage === 'EN' ? 'active' : ''}" data-action="set-lang" data-lang="EN">EN</button>
      <button type="button" class="lang-pill-btn ${selectedLanguage === 'ES' ? 'active' : ''}" data-action="set-lang" data-lang="ES">ES</button>
    </div>
  `;
}

function renderCommunityVotesCard(question) {
  const multiNoteHtml = question.hasMultiPromptSingleVoteNote
    ? `
      <div class="notice-box tertiary">
        <span>${ICONS.info}</span>
        <span>Nota del banco: el texto menciona elegir dos, pero la comunidad votó letras individuales (${escapeHtml(question.acceptedAnswers.join(', '))}).</span>
      </div>
    `
    : '';

  const rowsHtml = question.communityVotes
    .map((vote) => {
      const pct = Math.round(vote.sharePercent * 100);
      const widthPct = Math.max(3, Math.min(100, pct));
      return `
        <div class="vote-row">
          <div class="vote-row-top">
            <div style="display:flex;align-items:center;gap:8px;">
              <span class="vote-letter-box ${vote.isTopWinner ? 'winner' : ''}">${escapeHtml(vote.answerKey)}</span>
              ${vote.isTopWinner ? '<span class="color-secondary" style="font-size:12px;font-weight:600;">Mayoría comunidad</span>' : ''}
            </div>
            <span class="mono-stat" style="font-size:13px;">${vote.votes} votos (${pct}%)</span>
          </div>
          <div class="vote-track">
            <div class="vote-fill ${vote.isTopWinner ? 'winner' : ''}" style="width:${widthPct}%"></div>
          </div>
        </div>
      `;
    })
    .join('');

  return `
    <div class="community-card">
      <div class="community-header">
        <div style="display:flex;align-items:center;gap:8px;">
          <span class="color-primary">${ICONS.groups}</span>
          <strong style="font-size:14px;">Votos de la comunidad</strong>
        </div>
        <span style="font-size:12px;color:var(--on-surface-variant);font-weight:500;">
          ${question.commentsCount} comentarios · ${question.totalCommunityVotes} votos
        </span>
      </div>
      ${multiNoteHtml}
      ${rowsHtml}
    </div>
  `;
}

function renderOverrideButtons(questionNumber, currentOverride) {
  const isForcedFail = currentOverride === ManualOverride.FORCED_FAILED;
  const isForcedOk = currentOverride === ManualOverride.FORCED_CORRECT;
  return `
    <div class="override-row">
      <button type="button" class="btn ${isForcedFail ? 'btn-error' : 'btn-outlined-error'}" data-action="mark-failed" data-q="${questionNumber}">
        ${ICONS.errorOutline}
        <span>${isForcedFail ? 'Marcada fallida' : 'Marcar como fallida'}</span>
      </button>
      <button type="button" class="btn ${isForcedOk ? 'btn-secondary' : 'btn-outlined-secondary'}" data-action="mark-correct" data-q="${questionNumber}">
        ${ICONS.checkCircle}
        <span>${isForcedOk ? 'Marcada correcta' : 'Marcar como correcta'}</span>
      </button>
    </div>
  `;
}

// --- Screen Renderers ---

function renderHomeScreen() {
  const metrics = getComputedMetrics();
  const active = getLatestActiveSession();
  const bank = state.bank;

  let resumeHtml = '';
  if (active) {
    const total = Math.max(1, active.questionNumbers.length);
    const answered = Object.keys(active.answersByQuestion || {}).length;
    const progressPct = Math.min(100, Math.round(((active.currentIndex + 1) / total) * 100));
    const currentQNum = active.questionNumbers[active.currentIndex] || 0;
    const modeLabel = TEST_MODE_META[active.mode]?.labelEs || active.mode;
    const poolLabel = POOL_LABELS_ES[active.poolType] || active.poolType;

    resumeHtml = `
      <section class="card card-primary-soft">
        <div class="resume-header">
          <span class="pill-solid-primary">${escapeHtml(modeLabel)} · ${escapeHtml(poolLabel)}</span>
          <span class="mono-stat" style="color:var(--on-primary-container);">${escapeHtml(active.displayLanguage)} · ${active.currentIndex + 1}/${total}</span>
        </div>
        <div>
          <h2 class="top-title" style="color:var(--on-primary-container);margin-bottom:4px;">Sesión en curso</h2>
          <p style="margin:0 0 8px;font-size:12.5px;color:var(--on-primary-container);opacity:0.85;">
            ${answered} de ${total} respondidas · Pregunta actual #${currentQNum}
          </p>
          <div class="linear-progress rounded">
            <div class="linear-progress-bar" style="width:${progressPct}%"></div>
          </div>
        </div>
        <button type="button" class="btn btn-primary btn-full" data-action="resume-session" data-session="${escapeHtml(active.sessionId)}">
          ${ICONS.play}
          <span>Continuar donde lo dejé</span>
        </button>
      </section>
    `;
  }

  const syncConnected = Boolean(state.currentUser);
  const topBar = `
    <header class="top-bar">
      <div class="top-bar-inner">
        <div class="top-bar-left">
          <img src="./favicon.png" alt="ACE Exam" class="brand-icon" />
          <div class="top-titles">
            <h1 class="top-title">ACE Exam</h1>
            <p class="top-subtitle">Google Associate Cloud Engineer</p>
          </div>
        </div>
        <div class="top-actions">
          <button type="button" class="icon-btn" title="Cambiar tema claro/oscuro" aria-label="Cambiar tema" data-action="toggle-theme">
            ${ICONS.sunMoon}
          </button>
          <button type="button" class="icon-btn" title="Registro de traducciones" aria-label="Registro de traducciones" data-action="open-translations">
            ${ICONS.translate}
            ${metrics.openReportsCount > 0 ? `<span class="icon-badge">${metrics.openReportsCount}</span>` : ''}
          </button>
          <button type="button" class="icon-btn ${syncConnected ? 'sync-connected' : ''}" title="Sincronización Google" aria-label="Sincronización Google" data-action="open-sync">
            ${syncConnected ? ICONS.cloudDone : ICONS.cloudOff}
          </button>
        </div>
      </div>
    </header>
  `;

  const excludedNoticeHtml =
    bank && bank.excludedQuestions.length > 0
      ? `
        <button type="button" class="card card-md card-tertiary-soft" style="text-align:left;cursor:pointer;flex-direction:row;align-items:center;" data-action="open-excluded">
          <span class="color-tertiary" style="flex-shrink:0;">${ICONS.info}</span>
          <div style="flex:1;">
            <div style="font-size:14px;font-weight:600;color:var(--on-tertiary-container);">
              ${bank.tiedCount + bank.noVotesCount} preguntas excluidas del banco
            </div>
            <div style="font-size:12.5px;color:var(--on-tertiary-container);opacity:0.85;">
              ${bank.tiedCount} con empate comunitario y ${bank.noVotesCount} sin votos (#367). Toca para ver el detalle.
            </div>
          </div>
        </button>
      `
      : '';

  return {
    ambient: true,
    html: `
      ${topBar}
      <main class="main-content">
        ${resumeHtml}

        <section class="card">
          <div class="metrics-grid">
            <div>
              <div class="metric-value color-primary">${metrics.eligibleCount}</div>
              <div class="metric-label">Válidas</div>
            </div>
            <div>
              <div class="metric-value color-secondary">${metrics.masteredCount}</div>
              <div class="metric-label">OK</div>
            </div>
            <div>
              <div class="metric-value color-error">${metrics.failedCount}</div>
              <div class="metric-label">KO</div>
            </div>
            <div>
              <div class="metric-value color-tertiary">${metrics.unansweredCount}</div>
              <div class="metric-label">Sin ver</div>
            </div>
          </div>
        </section>

        <section style="display:flex;flex-direction:column;gap:12px;">
          <div class="section-header-row">
            <h2 class="section-title">Modos de práctica y examen</h2>
            <button type="button" class="combine-chip" data-action="open-config" data-pool="" data-random="">
              ${ICONS.tune}
              <span>Combinar</span>
            </button>
          </div>

          <div class="mode-cards-list">
            <button type="button" class="mode-card" data-action="open-config" data-pool="ALL" data-random="true">
              <div class="mode-icon-box" style="background:color-mix(in srgb, var(--primary) 14%, transparent);color:var(--primary);">
                ${ICONS.shuffle}
              </div>
              <div class="mode-card-body">
                <div class="mode-card-top">
                  <span class="mode-card-title">Selección aleatoria</span>
                  <span class="mode-card-badge" style="background:color-mix(in srgb, var(--primary) 12%, transparent);color:var(--primary);">10 / 25 / 50 / N</span>
                </div>
                <span class="mode-card-subtitle">Elige 10, 25, 50 o una cantidad personalizada en modo Práctica o Examen.</span>
              </div>
              <span class="color-muted">${ICONS.arrowForward}</span>
            </button>

            <button type="button" class="mode-card" data-action="open-config" data-pool="ALL" data-random="false">
              <div class="mode-icon-box" style="background:color-mix(in srgb, var(--secondary) 14%, transparent);color:var(--secondary);">
                ${ICONS.allInclusive}
              </div>
              <div class="mode-card-body">
                <div class="mode-card-top">
                  <span class="mode-card-title">Todas las preguntas</span>
                  <span class="mode-card-badge" style="background:color-mix(in srgb, var(--secondary) 12%, transparent);color:var(--secondary);">${metrics.eligibleCount} preguntas</span>
                </div>
                <span class="mode-card-subtitle">Recorre las ${metrics.eligibleCount} preguntas válidas del banco completo y retoma en cualquier momento.</span>
              </div>
              <span class="color-muted">${ICONS.arrowForward}</span>
            </button>

            <button type="button" class="mode-card" data-action="open-config" data-pool="FAILED_ONLY" data-random="">
              <div class="mode-icon-box" style="background:color-mix(in srgb, var(--error) 14%, transparent);color:var(--error);">
                ${ICONS.errorOutline}
              </div>
              <div class="mode-card-body">
                <div class="mode-card-top">
                  <span class="mode-card-title">Solo preguntas falladas</span>
                  <span class="mode-card-badge" style="background:color-mix(in srgb, var(--error) 12%, transparent);color:var(--error);">${metrics.failedCount} falladas</span>
                </div>
                <span class="mode-card-subtitle">
                  ${metrics.failedCount > 0
                    ? `Repasa las ${metrics.failedCount} preguntas que fallaste o marcaste manualmente para revisar.`
                    : 'Aún no tienes preguntas falladas. Aparecerán aquí al fallar o marcar alguna.'}
                </span>
              </div>
              <span class="color-muted">${ICONS.arrowForward}</span>
            </button>

            <button type="button" class="mode-card" data-action="open-config" data-pool="UNANSWERED_ONLY" data-random="">
              <div class="mode-icon-box" style="background:color-mix(in srgb, var(--tertiary) 14%, transparent);color:var(--tertiary);">
                ${ICONS.unanswered}
              </div>
              <div class="mode-card-body">
                <div class="mode-card-top">
                  <span class="mode-card-title">Solo no contestadas aún</span>
                  <span class="mode-card-badge" style="background:color-mix(in srgb, var(--tertiary) 12%, transparent);color:var(--tertiary);">${metrics.unansweredCount} sin ver</span>
                </div>
                <span class="mode-card-subtitle">
                  ${metrics.unansweredCount > 0
                    ? `Practica las ${metrics.unansweredCount} preguntas que aún no has respondido (excluye OK y KO).`
                    : 'Ya has respondido todas las preguntas válidas del banco (OK o KO).'}
                </span>
              </div>
              <span class="color-muted">${ICONS.arrowForward}</span>
            </button>
          </div>
        </section>

        ${excludedNoticeHtml}

        <button type="button" class="btn btn-primary btn-lg btn-full" data-action="open-config" data-pool="" data-random="">
          ${ICONS.tune}
          <span>Configurar nuevo test</span>
        </button>
      </main>
    `,
  };
}

function renderConfigScreen() {
  const metrics = getComputedMetrics();
  const cfg = state.config;
  const onlyUnansweredChecked = cfg.selectedPool === PoolType.UNANSWERED_ONLY;
  const availablePoolCount =
    cfg.selectedPool === PoolType.ALL
      ? metrics.eligibleCount
      : cfg.selectedPool === PoolType.FAILED_ONLY
        ? metrics.failedCount
        : metrics.unansweredCount;

  const parsedCustom = Math.max(1, parseInt(cfg.customCountText, 10) || 1);
  const requestedCount = cfg.useCustomCount ? parsedCustom : cfg.presetCount;
  const effectiveCount =
    cfg.selectedStrategy === SelectionType.RANDOM
      ? Math.min(requestedCount, Math.max(0, availablePoolCount))
      : availablePoolCount;

  const excludedCount = state.bank?.excludedQuestions.length || 0;

  return {
    ambient: false,
    html: `
      <header class="top-bar">
        <div class="top-bar-inner">
          <div class="top-bar-left">
            <button type="button" class="icon-btn" aria-label="Volver" data-action="go-home">${ICONS.arrowBack}</button>
            <h1 class="top-title">Configurar test</h1>
          </div>
        </div>
      </header>

      <main class="main-content with-bottom-bar">
        <section class="card">
          <h2 class="section-title">1. Origen de las preguntas</h2>
          <div class="chip-row">
            <button type="button" class="filter-chip ${cfg.selectedPool === PoolType.ALL ? 'selected' : ''}" data-action="cfg-pool" data-pool="ALL">
              Todo el banco (${metrics.eligibleCount})
            </button>
            <button type="button" class="filter-chip ${cfg.selectedPool === PoolType.FAILED_ONLY ? 'selected' : ''}" data-action="cfg-pool" data-pool="FAILED_ONLY">
              Solo falladas (${metrics.failedCount})
            </button>
            <button type="button" class="filter-chip ${cfg.selectedPool === PoolType.UNANSWERED_ONLY ? 'selected' : ''}" data-action="cfg-pool" data-pool="UNANSWERED_ONLY">
              No contestadas (${metrics.unansweredCount})
            </button>
          </div>

          <hr class="divider" />

          <label class="checkbox-row">
            <input type="checkbox" class="checkbox-control" ${onlyUnansweredChecked ? 'checked' : ''} data-action="cfg-toggle-unanswered" />
            <div style="flex:1;">
              <div style="font-size:14px;font-weight:500;">Solo no contestadas aún</div>
              <div style="font-size:12px;color:var(--on-surface-variant);">
                Excluye todas las ya contestadas (tanto OK como KO) y las marcadas manualmente.
              </div>
            </div>
          </label>

          ${onlyUnansweredChecked && cfg.previousPoolBeforeUnanswered === PoolType.FAILED_ONLY
            ? `<p style="margin:0;font-size:12px;color:var(--tertiary);">Nota: las preguntas falladas (KO) ya cuentan como contestadas y quedan excluidas.</p>`
            : ''}
          ${cfg.selectedPool === PoolType.FAILED_ONLY && metrics.failedCount === 0
            ? `<p style="margin:0;font-size:12px;color:var(--error);">Todavía no tienes preguntas falladas ni marcadas manualmente para repaso.</p>`
            : ''}
          ${cfg.selectedPool === PoolType.UNANSWERED_ONLY && metrics.unansweredCount === 0
            ? `<p style="margin:0;font-size:12px;color:var(--error);">Ya has contestado todas las preguntas válidas del banco (OK o KO).</p>`
            : ''}
        </section>

        <section class="card">
          <h2 class="section-title">2. Selección y cantidad</h2>
          <div class="chip-row">
            <button type="button" class="filter-chip ${cfg.selectedStrategy === SelectionType.RANDOM ? 'selected' : ''}" data-action="cfg-strategy" data-strategy="RANDOM">
              Selección aleatoria
            </button>
            <button type="button" class="filter-chip ${cfg.selectedStrategy === SelectionType.ALL_QUESTIONS ? 'selected' : ''}" data-action="cfg-strategy" data-strategy="ALL_QUESTIONS">
              Todas las preguntas
            </button>
          </div>

          ${cfg.selectedStrategy === SelectionType.RANDOM
            ? `
              <div style="font-size:13px;font-weight:600;color:var(--on-surface-variant);">Número de preguntas:</div>
              <div class="chip-row">
                ${[10, 25, 50]
                  .map(
                    (n) => `
                  <button type="button" class="filter-chip ${!cfg.useCustomCount && cfg.presetCount === n ? 'selected' : ''}" data-action="cfg-preset-count" data-count="${n}">${n}</button>
                `
                  )
                  .join('')}
                <button type="button" class="filter-chip ${cfg.useCustomCount ? 'selected' : ''}" data-action="cfg-custom-mode">Personalizada</button>
              </div>
              ${cfg.useCustomCount
                ? `
                  <div>
                    <label for="custom-count-input" style="display:block;font-size:12px;color:var(--on-surface-variant);margin-bottom:6px;">
                      ${availablePoolCount > 0 ? `Cantidad personalizada (1–${availablePoolCount})` : 'Cantidad personalizada'}
                    </label>
                    <input id="custom-count-input" type="number" min="1" max="999" class="text-input" value="${escapeHtml(cfg.customCountText)}" data-action="cfg-custom-input" />
                  </div>
                `
                : ''}
              ${availablePoolCount > 0 && availablePoolCount < requestedCount
                ? `<p style="margin:0;font-size:12px;color:var(--tertiary);">Solo hay ${availablePoolCount} preguntas en este origen; se incluirán todas ellas.</p>`
                : ''}
            `
            : `
              <label class="switch-row">
                <div style="flex:1;">
                  <div style="font-size:14px;font-weight:500;">Barajar orden completo</div>
                  <div style="font-size:12px;color:var(--on-surface-variant);">Desactivado mantiene el orden numérico del examen.</div>
                </div>
                <input type="checkbox" class="switch-input" ${cfg.shuffleAllQuestions ? 'checked' : ''} data-action="cfg-shuffle-all" />
              </label>
            `}
        </section>

        <section class="card">
          <h2 class="section-title">3. Modalidad de corrección</h2>
          <div style="display:flex;flex-direction:column;gap:10px;">
            ${Object.values(TestMode)
              .map((mode) => {
                const meta = TEST_MODE_META[mode];
                const isSel = cfg.selectedMode === mode;
                return `
                  <button type="button" class="mode-option-card ${isSel ? 'selected' : ''}" data-action="cfg-mode" data-mode="${mode}">
                    <span style="font-size:14px;font-weight:600;color:${isSel ? 'var(--on-primary-container)' : 'var(--on-surface)'};">${escapeHtml(meta.labelEs)}</span>
                    <span style="font-size:12.5px;color:var(--on-surface-variant);">${escapeHtml(meta.descriptionEs)}</span>
                  </button>
                `;
              })
              .join('')}
          </div>
        </section>

        ${excludedCount > 0
          ? `
            <div style="display:flex;align-items:flex-start;gap:8px;font-size:12.5px;color:var(--on-surface-variant);">
              <span style="flex-shrink:0;">${ICONS.info}</span>
              <span>Idioma principal: inglés (puedes cambiar a castellano en cualquier pregunta sin salir del test). ${excludedCount} preguntas empatadas o sin votos excluidas.</span>
            </div>
          `
          : ''}

        ${cfg.error ? `<p style="margin:0;color:var(--error);font-weight:500;">${escapeHtml(cfg.error)}</p>` : ''}
      </main>

      <div class="bottom-bar">
        <div class="bottom-bar-inner">
          <button type="button" class="btn btn-primary btn-lg btn-full" ${availablePoolCount <= 0 || effectiveCount <= 0 ? 'disabled' : ''} data-action="start-configured-test">
            ${ICONS.play}
            <span>${effectiveCount > 0 ? `Iniciar (${effectiveCount} preguntas)` : 'Sin preguntas disponibles'}</span>
          </button>
        </div>
      </div>
    `,
  };
}

function renderActiveTestScreen() {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || !state.bank) {
    return {
      ambient: false,
      html: `
        <div class="empty-state">
          <p>No se encontró la sesión solicitada.</p>
          <button type="button" class="btn btn-primary" data-action="go-home">Volver al inicio</button>
        </div>
      `,
    };
  }

  const questions = session.questionNumbers.map((n) => state.bank.questionsByNumber.get(n)).filter(Boolean);
  if (questions.length === 0) {
    return {
      ambient: false,
      html: `
        <div class="empty-state">
          <p>Las preguntas de esta sesión no están disponibles.</p>
          <button type="button" class="btn btn-primary" data-action="go-home">Volver al inicio</button>
        </div>
      `,
    };
  }

  const safeIdx = Math.max(0, Math.min(session.currentIndex, questions.length - 1));
  const question = questions[safeIdx];
  const total = questions.length;
  const answeredCount = questions.filter((q) => Boolean(session.answersByQuestion[String(q.number)])).length;
  const selectedNorm = session.answersByQuestion[String(question.number)] || '';
  const selectedSet = selectionToSet(selectedNorm);
  const isPracticeRevealed =
    session.mode === TestMode.PRACTICE && (session.revealedNumbers || []).includes(question.number);
  const isLast = safeIdx === total - 1;
  const progressRec = state.progressByQuestion[String(question.number)] || null;
  const currentOverride = progressRec?.manualOverride || ManualOverride.NONE;
  const canCheckPractice = selectedSet.size >= question.requiredSelectionCount;
  const lang = session.displayLanguage || DisplayLanguage.EN;
  const progressPct = Math.round(((safeIdx + 1) / total) * 100);

  const overrideBadgeHtml =
    currentOverride !== ManualOverride.NONE
      ? `<span class="tag-chip ${currentOverride === ManualOverride.FORCED_FAILED ? 'tag-error' : 'tag-secondary'}">
           ${currentOverride === ManualOverride.FORCED_FAILED ? 'Marcada como fallida' : 'Marcada como correcta'}
         </span>`
      : '';

  const diagramNoticeHtml = question.hasExternalDiagramPlaceholder
    ? `
      <div class="notice-box tertiary">
        <span style="flex-shrink:0;">${ICONS.info}</span>
        <span>El enunciado original incluía una imagen/diagrama externo ([sampleXML/...]) no adjunto en el archivo JSON.</span>
      </div>
    `
    : '';

  const winnerSet = selectionToSet(question.primaryWinnerAnswer);
  const choicesHtml = question.choices
    .map((ch) => {
      const isSelected = selectedSet.has(ch.key);
      const isWinner = winnerSet.has(ch.key);
      let cls = 'choice-card';
      if (isPracticeRevealed && isWinner) cls += ' revealed-winner';
      else if (isPracticeRevealed && isSelected && !isWinner) cls += ' revealed-wrong';
      else if (isSelected) cls += ' selected';

      const text = lang === DisplayLanguage.EN ? ch.textEn : ch.textEs;
      return `
        <button type="button" class="${cls}" data-action="toggle-choice" data-key="${escapeHtml(ch.key)}">
          <span class="choice-letter">${escapeHtml(ch.key)}</span>
          <span class="choice-text">${escapeHtml(text)}</span>
          ${isPracticeRevealed && isWinner ? `<span class="color-secondary" style="flex-shrink:0;">${ICONS.check}</span>` : ''}
        </button>
      `;
    })
    .join('');

  let feedbackSectionHtml = '';
  if (isPracticeRevealed) {
    const autoCorrect = isSelectionCorrect(question, selectedNorm);
    const effectiveCorrect =
      currentOverride === ManualOverride.FORCED_CORRECT
        ? true
        : currentOverride === ManualOverride.FORCED_FAILED
          ? false
          : autoCorrect;

    let bannerTitle = '';
    if (currentOverride === ManualOverride.FORCED_CORRECT) {
      bannerTitle = 'Marcada manualmente como correcta';
    } else if (currentOverride === ManualOverride.FORCED_FAILED) {
      bannerTitle = 'Marcada manualmente como fallida (para repaso)';
    } else if (autoCorrect) {
      bannerTitle = `¡Correcta! Coincide con la comunidad (${question.primaryWinnerAnswer})`;
    } else {
      bannerTitle = `Incorrecta · La comunidad eligió ${question.primaryWinnerAnswer}`;
    }

    feedbackSectionHtml = `
      <section style="display:flex;flex-direction:column;gap:12px;">
        <div class="feedback-banner ${effectiveCorrect ? 'ok' : 'ko'}">
          <span style="flex-shrink:0;">${effectiveCorrect ? ICONS.checkCircle : ICONS.errorOutline}</span>
          <div>
            <div style="font-size:14px;font-weight:600;">${escapeHtml(bannerTitle)}</div>
            <div style="font-size:12px;opacity:0.86;">Tu selección: ${escapeHtml(selectedNorm || 'Ninguna')}</div>
          </div>
        </div>
        ${renderCommunityVotesCard(question)}
        ${renderOverrideButtons(question.number, currentOverride)}
      </section>
    `;
  } else if (session.mode === TestMode.EXAM) {
    feedbackSectionHtml = `
      <section style="display:flex;flex-direction:column;gap:6px;">
        <div style="font-size:12px;font-weight:500;color:var(--on-surface-variant);">Marcado manual para tu banco de repaso:</div>
        ${renderOverrideButtons(question.number, currentOverride)}
      </section>
    `;
  }

  let primaryBottomActionHtml = '';
  if (session.mode === TestMode.PRACTICE && !isPracticeRevealed) {
    primaryBottomActionHtml = `
      <button type="button" class="btn btn-primary" style="flex:1;" ${!canCheckPractice ? 'disabled' : ''} data-action="check-practice">
        Comprobar respuesta
      </button>
    `;
  } else if (!isLast) {
    primaryBottomActionHtml = `
      <button type="button" class="btn btn-primary" style="flex:1;" data-action="next-question">
        <span>Siguiente</span>
        ${ICONS.arrowForward}
      </button>
    `;
  } else {
    const remaining = total - answeredCount;
    primaryBottomActionHtml = `
      <button type="button" class="btn btn-secondary" style="flex:1;" data-action="${remaining > 0 && session.mode === TestMode.EXAM ? 'open-finish-dialog' : 'finish-test'}">
        ${ICONS.checkCircle}
        <span>Finalizar examen</span>
      </button>
    `;
  }

  const promptText = lang === DisplayLanguage.EN ? question.textEn : question.textEs;

  return {
    ambient: false,
    html: `
      <header class="top-bar">
        <div class="top-bar-inner">
          <div class="top-bar-left">
            <button type="button" class="icon-btn" title="Pausar y volver al inicio" aria-label="Pausar y volver al inicio" data-action="go-home">${ICONS.close}</button>
            <div class="top-titles">
              <div class="mono-stat">${safeIdx + 1} / ${total}</div>
              <div class="top-subtitle">Pregunta #${question.number} · ${escapeHtml(TEST_MODE_META[session.mode]?.labelEs || session.mode)}</div>
            </div>
          </div>
          <div class="top-actions">
            ${renderLanguageToggle(lang)}
            <button type="button" class="icon-btn" title="Reportar traducción" aria-label="Reportar traducción" data-action="open-report" data-q="${question.number}">${ICONS.flag}</button>
            <button type="button" class="icon-btn" title="Mapa de preguntas" aria-label="Mapa de preguntas" data-action="open-grid">${ICONS.apps}</button>
          </div>
        </div>
        <div class="linear-progress"><div class="linear-progress-bar" style="width:${progressPct}%"></div></div>
      </header>

      <main class="main-content with-bottom-bar">
        <section class="card">
          <div class="badge-row">
            <span class="tag-chip tag-primary mono-badge">#${question.number}</span>
            ${question.isMultiSelect ? `<span class="tag-chip tag-tertiary">Elige ${question.requiredSelectionCount} opciones</span>` : ''}
            ${overrideBadgeHtml}
          </div>
          ${diagramNoticeHtml}
          <p class="question-prompt">${escapeHtml(promptText)}</p>
        </section>

        <section class="choices-list">
          ${choicesHtml}
        </section>

        ${feedbackSectionHtml}
      </main>

      <div class="bottom-bar">
        <div class="bottom-bar-inner">
          <button type="button" class="btn btn-outlined" ${safeIdx <= 0 ? 'disabled' : ''} aria-label="Anterior" data-action="prev-question">
            ${ICONS.arrowBack}
          </button>
          ${primaryBottomActionHtml}
          ${session.mode === TestMode.EXAM && !isLast
            ? `<button type="button" class="btn btn-outlined" data-action="open-finish-dialog">Terminar</button>`
            : ''}
        </div>
      </div>
    `,
  };
}

function renderSummaryScreen() {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || !state.bank) {
    return {
      ambient: false,
      html: `
        <div class="empty-state">
          <p>No se encontró el resumen solicitado.</p>
          <button type="button" class="btn btn-primary" data-action="go-home">Volver al inicio</button>
        </div>
      `,
    };
  }

  const questions = session.questionNumbers.map((n) => state.bank.questionsByNumber.get(n)).filter(Boolean);
  const items = questions.map((q) => {
    const selected = session.answersByQuestion[String(q.number)] || '';
    const autoCorrect = isSelectionCorrect(q, selected);
    const override = state.progressByQuestion[String(q.number)]?.manualOverride || ManualOverride.NONE;
    const effectiveCorrect =
      override === ManualOverride.FORCED_CORRECT
        ? true
        : override === ManualOverride.FORCED_FAILED
          ? false
          : autoCorrect;
    return { q, selected, effectiveCorrect, override };
  });

  const total = Math.max(1, items.length);
  const correctCount = items.filter((i) => i.effectiveCorrect).length;
  const failedCount = items.length - correctCount;
  const manualCount = items.filter((i) => i.override !== ManualOverride.NONE).length;
  const percent = Math.round((correctCount / total) * 100);
  const lang = session.displayLanguage || DisplayLanguage.EN;

  const filtered = items.filter((item) => {
    if (state.summaryFilter === 'FAILED') return !item.effectiveCorrect;
    if (state.summaryFilter === 'CORRECT') return item.effectiveCorrect;
    if (state.summaryFilter === 'MANUAL') return item.override !== ManualOverride.NONE;
    return true;
  });

  const cardsHtml = filtered
    .map(({ q, selected, effectiveCorrect, override }) => {
      const expanded =
        state.expandedSummaryQuestions[q.number] !== undefined
          ? state.expandedSummaryQuestions[q.number]
          : !effectiveCorrect;
      const qText = lang === DisplayLanguage.EN ? q.textEn : q.textEs;

      const expandedHtml = expanded
        ? `
          <div style="display:flex;flex-direction:column;gap:10px;padding-top:8px;">
            <p style="margin:0;font-size:14px;font-weight:500;white-space:pre-wrap;">${escapeHtml(qText)}</p>
            <div style="display:flex;flex-direction:column;gap:6px;">
              ${q.choices
                .map((ch) => {
                  const isWin = selectionToSet(q.primaryWinnerAnswer).has(ch.key);
                  const isUser = selectionToSet(selected).has(ch.key);
                  const bg = isWin
                    ? 'color-mix(in srgb, var(--secondary-container) 62%, var(--surface))'
                    : isUser
                      ? 'color-mix(in srgb, var(--error-container) 62%, var(--surface))'
                      : 'color-mix(in srgb, var(--surface-variant) 42%, var(--surface))';
                  const chText = lang === DisplayLanguage.EN ? ch.textEn : ch.textEs;
                  return `
                    <div style="display:flex;gap:8px;padding:10px;border-radius:10px;background:${bg};font-size:12.5px;">
                      <span class="mono-badge">${escapeHtml(ch.key)}.</span>
                      <span style="flex:1;white-space:pre-wrap;">${escapeHtml(chText)}</span>
                    </div>
                  `;
                })
                .join('')}
            </div>
            ${renderCommunityVotesCard(q)}
            ${renderOverrideButtons(q.number, override)}
            <button type="button" class="btn btn-outlined btn-full" data-action="open-report" data-q="${q.number}">
              ${ICONS.flag}
              <span>Reportar error de traducción</span>
            </button>
          </div>
        `
        : `<p style="margin:0;font-size:12.5px;color:var(--on-surface-variant);display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;">${escapeHtml(qText)}</p>`;

      return `
        <article class="card card-md ${effectiveCorrect ? 'summary-card-ok' : 'summary-card-ko'}">
          <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;">
            <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;">
              <span class="${effectiveCorrect ? 'color-secondary' : 'color-error'}">${effectiveCorrect ? ICONS.checkCircle : ICONS.errorOutline}</span>
              <span class="mono-stat">#${q.number}</span>
              <span class="tag-chip tag-neutral mono-badge">Tú: ${escapeHtml(selected || '—')} · Com: ${escapeHtml(q.primaryWinnerAnswer)}</span>
            </div>
            <button type="button" class="btn btn-text" data-action="toggle-summary-expand" data-q="${q.number}">
              ${expanded ? 'Ocultar' : 'Revisar'}
            </button>
          </div>
          ${expandedHtml}
        </article>
      `;
    })
    .join('');

  return {
    ambient: false,
    html: `
      <header class="top-bar">
        <div class="top-bar-inner">
          <h1 class="top-title">Resumen del test</h1>
          <div class="top-actions">
            ${renderLanguageToggle(lang)}
          </div>
        </div>
      </header>

      <main class="main-content">
        <section class="card card-primary-soft">
          <div>
            <p class="display-score">${percent}% de acierto</p>
            <p style="margin:4px 0 0;font-size:14px;color:var(--on-primary-container);opacity:0.85;">
              ${correctCount} correctas · ${failedCount} falladas · ${manualCount} marcadas
            </p>
          </div>
          <button type="button" class="btn btn-primary btn-full" data-action="go-home">
            ${ICONS.home}
            <span>Volver al inicio</span>
          </button>
        </section>

        <div class="chip-row">
          ${[
            ['ALL', 'Todas'],
            ['FAILED', 'Falladas'],
            ['CORRECT', 'Acertadas'],
            ['MANUAL', 'Marcadas'],
          ]
            .map(
              ([id, label]) => `
            <button type="button" class="filter-chip ${state.summaryFilter === id ? 'selected' : ''}" data-action="summary-filter" data-filter="${id}">${label}</button>
          `
            )
            .join('')}
        </div>

        ${cardsHtml}
      </main>
    `,
  };
}

function renderTranslationsScreen() {
  const allReports = Object.values(state.reportsById).sort(
    (a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0)
  );
  const filtered = allReports.filter((rep) => {
    if (state.registryFilter === 'OPEN') return rep.status !== TranslationReportStatus.REVIEWED;
    if (state.registryFilter === 'REVIEWED') return rep.status === TranslationReportStatus.REVIEWED;
    return true;
  });

  const bodyHtml =
    allReports.length === 0
      ? `
        <div class="empty-state">
          <span class="color-primary" style="transform:scale(1.8);">${ICONS.translate}</span>
          <h2 style="margin:8px 0 0;font-size:17px;">Sin errores de traducción registrados</h2>
          <p style="margin:0;max-width:440px;color:var(--on-surface-variant);">
            Cuando encuentres una traducción confusa durante un test, toca el icono de bandera para guardarla aquí y corregirla en futuras versiones.
          </p>
        </div>
      `
      : `
        <div class="chip-row">
          ${[
            ['ALL', 'Todos'],
            ['OPEN', 'Pendientes'],
            ['REVIEWED', 'Revisados'],
          ]
            .map(
              ([id, label]) => `
            <button type="button" class="filter-chip ${state.registryFilter === id ? 'selected' : ''}" data-action="registry-filter" data-filter="${id}">${label}</button>
          `
            )
            .join('')}
        </div>
        ${filtered
          .map((rep) => {
            const isReviewed = rep.status === TranslationReportStatus.REVIEWED;
            const partLabel = PART_LABELS_ES[rep.affectedPart] || rep.affectedPart;
            return `
              <article class="card card-md">
                <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap;">
                  <div style="display:flex;align-items:center;gap:8px;">
                    <span class="mono-stat">Pregunta #${rep.questionNumber}</span>
                    <span class="tag-chip tag-primary">${escapeHtml(partLabel)}</span>
                  </div>
                  <span class="tag-chip ${isReviewed ? 'tag-secondary' : 'tag-tertiary'}">
                    ${isReviewed ? 'Revisado' : 'Pendiente'}
                  </span>
                </div>

                ${rep.userNote ? `<p style="margin:0;font-size:14px;font-weight:500;">Nota: ${escapeHtml(rep.userNote)}</p>` : ''}

                <div class="notice-box surface" style="flex-direction:column;gap:8px;">
                  <div style="color:var(--on-surface-variant);white-space:pre-wrap;">EN: ${escapeHtml(rep.questionTextEn)}</div>
                  ${rep.optionsSnapshotEn ? `<div style="color:var(--on-surface-variant);white-space:pre-wrap;">${escapeHtml(rep.optionsSnapshotEn)}</div>` : ''}
                  <hr class="divider" style="width:100%;" />
                  <div style="color:var(--on-surface);white-space:pre-wrap;">ES: ${escapeHtml(rep.questionTextEs)}</div>
                  ${rep.optionsSnapshotEs ? `<div style="color:var(--on-surface);white-space:pre-wrap;">${escapeHtml(rep.optionsSnapshotEs)}</div>` : ''}
                </div>

                <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;">
                  ${!isReviewed
                    ? `
                      <button type="button" class="btn btn-outlined" data-action="edit-report" data-id="${escapeHtml(rep.reportId)}">
                        ${ICONS.edit}<span>Editar</span>
                      </button>
                      <button type="button" class="btn btn-primary" style="flex:1;" data-action="review-report" data-id="${escapeHtml(rep.reportId)}">
                        ${ICONS.checkCircle}<span>Marcar revisado</span>
                      </button>
                    `
                    : '<div style="flex:1;"></div>'}
                  <button type="button" class="icon-btn color-error" title="Eliminar reporte" aria-label="Eliminar reporte" data-action="delete-report" data-id="${escapeHtml(rep.reportId)}">
                    ${ICONS.trash}
                  </button>
                </div>
              </article>
            `;
          })
          .join('')}
      `;

  return {
    ambient: false,
    html: `
      <header class="top-bar">
        <div class="top-bar-inner">
          <div class="top-bar-left">
            <button type="button" class="icon-btn" aria-label="Volver" data-action="go-home">${ICONS.arrowBack}</button>
            <div class="top-titles">
              <h1 class="top-title">Errores de traducción</h1>
              <p class="top-subtitle">${allReports.length} registro(s) guardados</p>
            </div>
          </div>
          ${allReports.length > 0
            ? `<button type="button" class="icon-btn" title="Exportar JSON" aria-label="Exportar registro JSON" data-action="export-reports">${ICONS.download}</button>`
            : ''}
        </div>
      </header>
      <main class="main-content">${bodyHtml}</main>
    `,
  };
}

// --- Modal Renderer ---

function renderModal() {
  if (!state.modal) {
    modalRoot.innerHTML = '';
    return;
  }

  let contentHtml = '';
  if (state.modal === 'sync') {
    const user = state.currentUser;
    let statusLine = 'Listo para sincronizar';
    let statusColor = 'var(--primary)';
    if (state.syncStatus.kind === 'syncing') {
      statusLine = 'Sincronizando con la nube…';
    } else if (state.syncStatus.kind === 'synced') {
      const timeStr = new Date(state.syncStatus.timestamp).toLocaleTimeString();
      statusLine = `${state.syncStatus.summary} · ${timeStr}`;
      statusColor = 'var(--secondary)';
    } else if (state.syncStatus.kind === 'error') {
      statusLine = `Error: ${state.syncStatus.error}`;
      statusColor = 'var(--error)';
    }

    contentHtml = `
      <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;">
        <div style="display:flex;align-items:center;gap:10px;">
          <span class="${user ? 'color-secondary' : 'color-primary'}">${user ? ICONS.cloudDone : ICONS.cloudOff}</span>
          <h2 class="top-title">Sincronización entre dispositivos</h2>
        </div>
        <button type="button" class="icon-btn" aria-label="Cerrar" data-action="close-modal">${ICONS.close}</button>
      </div>

      <div class="notice-box primary">
        <span class="color-primary" style="flex-shrink:0;">${ICONS.lock}</span>
        <span>Privacidad garantizada: el inicio de sesión con Google es opcional y solo guarda tu progreso de examen, preguntas falladas y reportes de traducción en tu espacio privado. Cero analítica ni seguimiento.</span>
      </div>

      ${!user
        ? `
          <p style="margin:0;font-size:14px;color:var(--on-surface-variant);">
            Actualmente estás en modo local (todo se guarda en este navegador). Conecta tu cuenta de Google para continuar tus tests indistintamente desde el móvil y desde el PC.
          </p>
          <button type="button" class="btn btn-primary btn-lg btn-full" ${state.authLoading ? 'disabled' : ''} data-action="google-sign-in">
            ${state.authLoading ? '<span class="spinner" style="width:20px;height:20px;border-width:2px;"></span>' : 'Conectar con Google'}
          </button>
        `
        : `
          <div class="notice-box surface" style="flex-direction:column;gap:4px;">
            <strong style="font-size:15px;">${escapeHtml(user.displayName || 'Cuenta Google conectada')}</strong>
            ${user.email ? `<span style="font-size:12.5px;color:var(--on-surface-variant);">${escapeHtml(user.email)}</span>` : ''}
            <span style="margin-top:4px;font-size:12.5px;font-weight:600;color:${statusColor};">${escapeHtml(statusLine)}</span>
          </div>
          <div style="display:flex;gap:10px;">
            <button type="button" class="btn btn-primary" style="flex:1;" ${state.syncStatus.kind === 'syncing' ? 'disabled' : ''} data-action="sync-now">
              ${ICONS.sync}<span>Sincronizar ahora</span>
            </button>
            <button type="button" class="btn btn-outlined" data-action="google-sign-out">Cerrar sesión</button>
          </div>
        `}

      ${state.authError ? `<p style="margin:0;font-size:12.5px;color:var(--error);">${escapeHtml(state.authError)}</p>` : ''}
    `;
  } else if (state.modal === 'excluded') {
    const excluded = state.bank?.excludedQuestions || [];
    contentHtml = `
      <div style="display:flex;align-items:center;gap:10px;">
        <span class="color-tertiary">${ICONS.info}</span>
        <h2 class="top-title">Preguntas excluidas del banco (${excluded.length})</h2>
      </div>
      <p style="margin:0;font-size:13.5px;color:var(--on-surface-variant);">
        Se excluyen automáticamente las preguntas donde hay empate en votos de la comunidad o no existen votos registrados:
      </p>
      <div style="display:flex;flex-direction:column;gap:8px;">
        ${excluded
          .map(
            (item) => `
          <div class="notice-box surface" style="justify-content:space-between;align-items:center;">
            <span class="mono-stat">Pregunta #${item.number}</span>
            <span class="color-tertiary" style="font-weight:600;">${item.reason === 'TIE' ? `Empate (${escapeHtml(item.summaryVotes)})` : 'Sin votos'}</span>
          </div>
        `
          )
          .join('')}
      </div>
      <button type="button" class="btn btn-primary btn-full" data-action="close-modal">Entendido</button>
    `;
  } else if (state.modal === 'grid') {
    const session = state.sessionsById[state.activeSessionId];
    const total = session?.questionNumbers.length || 0;
    const answered = Object.keys(session?.answersByQuestion || {}).length;
    contentHtml = `
      <div style="display:flex;align-items:center;justify-content:space-between;">
        <h2 class="top-title">Mapa de preguntas (${answered}/${total} respondidas)</h2>
        <button type="button" class="icon-btn" aria-label="Cerrar" data-action="close-modal">${ICONS.close}</button>
      </div>
      <div class="question-grid">
        ${(session?.questionNumbers || [])
          .map((qNum, idx) => {
            const isCurr = idx === session.currentIndex;
            const isAns = Boolean(session.answersByQuestion[String(qNum)]);
            const cls = isCurr ? 'grid-cell current' : isAns ? 'grid-cell answered' : 'grid-cell';
            return `<button type="button" class="${cls}" data-action="grid-jump" data-idx="${idx}">${idx + 1}</button>`;
          })
          .join('')}
      </div>
    `;
  } else if (state.modal === 'finish') {
    const session = state.sessionsById[state.activeSessionId];
    const total = session?.questionNumbers.length || 0;
    const answered = Object.keys(session?.answersByQuestion || {}).length;
    const unanswered = total - answered;
    contentHtml = `
      <h2 class="top-title">¿Finalizar examen ahora?</h2>
      <p style="margin:0;font-size:14px;color:var(--on-surface-variant);">
        ${unanswered > 0
          ? `Tienes ${unanswered} pregunta(s) sin responder de ${total}. Al finalizar verás la corrección completa y los votos de la comunidad.`
          : `Has respondido las ${total} preguntas. ¿Quieres pasar al resumen y corrección?`}
      </p>
      <div style="display:flex;justify-content:flex-end;gap:10px;margin-top:4px;">
        <button type="button" class="btn btn-text" data-action="close-modal">Seguir en el test</button>
        <button type="button" class="btn btn-primary" data-action="finish-test">Ver resultados</button>
      </div>
    `;
  } else if (state.modal === 'report') {
    const p = state.modalPayload || {};
    const selectedPart = p.affectedPart || AffectedTranslationPart.BOTH;
    const note = p.userNote || '';
    const isEditing = Boolean(p.editingReportId);
    const enSnippet = (p.questionTextEn || '').slice(0, 140) + ((p.questionTextEn || '').length > 140 ? '…' : '');
    const esSnippet = (p.questionTextEs || '').slice(0, 140) + ((p.questionTextEs || '').length > 140 ? '…' : '');

    contentHtml = `
      <div style="display:flex;align-items:center;gap:10px;">
        <span class="color-primary">${ICONS.translate}</span>
        <h2 class="top-title">${isEditing ? `Editar reporte · Pregunta #${p.questionNumber}` : `Reportar error de traducción (#${p.questionNumber})`}</h2>
      </div>
      <p style="margin:0;font-size:14px;">¿Qué parte tiene una traducción incorrecta o confusa?</p>
      <div class="chip-row">
        ${Object.values(AffectedTranslationPart)
          .map(
            (part) => `
          <button type="button" class="filter-chip ${selectedPart === part ? 'selected' : ''}" data-action="report-part" data-part="${part}">${escapeHtml(PART_LABELS_ES[part])}</button>
        `
          )
          .join('')}
      </div>
      <div class="notice-box surface" style="flex-direction:column;gap:6px;">
        <div style="color:var(--on-surface-variant);">EN: ${escapeHtml(enSnippet)}</div>
        <hr class="divider" style="width:100%;" />
        <div>ES: ${escapeHtml(esSnippet)}</div>
      </div>
      <div>
        <label for="report-note-input" style="display:block;font-size:12px;color:var(--on-surface-variant);margin-bottom:6px;">Detalle o corrección sugerida (opcional)</label>
        <textarea id="report-note-input" rows="3" maxlength="1000" class="textarea-input" placeholder="Ej. 'Managed instance group' mal traducido en opción C">${escapeHtml(note)}</textarea>
      </div>
      <div style="display:flex;justify-content:flex-end;gap:10px;">
        <button type="button" class="btn btn-text" data-action="close-modal">Cancelar</button>
        <button type="button" class="btn btn-primary" data-action="submit-report">${isEditing ? 'Guardar cambios' : 'Guardar en registro'}</button>
      </div>
    `;
  }

  modalRoot.innerHTML = `
    <div class="modal-backdrop" data-action="backdrop-close">
      <div class="modal-panel" role="dialog" aria-modal="true">
        ${contentHtml}
      </div>
    </div>
  `;
}

function renderModalOnlyIfOpen() {
  if (state.modal) renderModal();
}

function render(options = {}) {
  const prevScrollY = window.scrollY;

  if (state.isLoading) {
    appEl.className = 'app-shell';
    appEl.innerHTML = `
      <div class="loading-screen">
        <div class="spinner" aria-hidden="true"></div>
        <p style="color:var(--on-surface-variant);">Cargando banco bilingüe ACE…</p>
      </div>
    `;
    renderModal();
    return;
  }

  if (state.loadError) {
    appEl.className = 'app-shell';
    appEl.innerHTML = `
      <div class="empty-state">
        <h1 class="top-title">No se pudo cargar el banco de preguntas</h1>
        <p style="color:var(--error);max-width:480px;">${escapeHtml(state.loadError)}</p>
      </div>
    `;
    renderModal();
    return;
  }

  let view;
  if (state.route === 'config') view = renderConfigScreen();
  else if (state.route === 'test') view = renderActiveTestScreen();
  else if (state.route === 'summary') view = renderSummaryScreen();
  else if (state.route === 'translations') view = renderTranslationsScreen();
  else view = renderHomeScreen();

  appEl.className = view.ambient ? 'app-shell has-ambient-bg' : 'app-shell';
  appEl.innerHTML = view.html;
  renderModal();

  if (options.scrollTop) {
    window.scrollTo({ top: 0, behavior: 'instant' });
  } else {
    window.scrollTo({ top: prevScrollY, behavior: 'instant' });
  }
}

// --- Event Delegation ---

document.addEventListener('click', async (e) => {
  const target = e.target.closest('[data-action]');
  if (!target) return;
  const action = target.dataset.action;

  if (action === 'backdrop-close') {
    if (e.target === target) {
      state.modal = null;
      state.modalPayload = null;
      renderModal();
    }
    return;
  }

  switch (action) {
    case 'toggle-theme':
      toggleTheme();
      break;
    case 'go-home':
      state.route = 'home';
      state.modal = null;
      render({ scrollTop: true });
      break;
    case 'open-config': {
      const pool = target.dataset.pool || null;
      const rndRaw = target.dataset.random;
      const rnd = rndRaw === 'true' ? true : rndRaw === 'false' ? false : null;
      openConfigurator(pool, rnd);
      break;
    }
    case 'resume-session':
      state.activeSessionId = target.dataset.session;
      state.route = 'test';
      render({ scrollTop: true });
      break;
    case 'open-translations':
      state.route = 'translations';
      render({ scrollTop: true });
      break;
    case 'open-sync':
      state.authError = null;
      state.modal = 'sync';
      renderModal();
      break;
    case 'open-excluded':
      state.modal = 'excluded';
      renderModal();
      break;
    case 'close-modal':
      state.modal = null;
      state.modalPayload = null;
      renderModal();
      break;
    case 'cfg-pool': {
      const pool = target.dataset.pool;
      if (pool !== PoolType.UNANSWERED_ONLY) {
        state.config.previousPoolBeforeUnanswered = pool;
      } else if (state.config.selectedPool !== PoolType.UNANSWERED_ONLY) {
        state.config.previousPoolBeforeUnanswered = state.config.selectedPool;
      }
      state.config.selectedPool = pool;
      state.config.error = null;
      render();
      break;
    }
    case 'cfg-strategy':
      state.config.selectedStrategy = target.dataset.strategy;
      render();
      break;
    case 'cfg-preset-count':
      state.config.useCustomCount = false;
      state.config.presetCount = Number(target.dataset.count);
      render();
      break;
    case 'cfg-custom-mode':
      state.config.useCustomCount = true;
      render();
      break;
    case 'cfg-mode':
      state.config.selectedMode = target.dataset.mode;
      render();
      break;
    case 'start-configured-test':
      createAndStartTest();
      break;
    case 'set-lang':
      setSessionLanguage(target.dataset.lang);
      break;
    case 'toggle-choice': {
      const session = state.sessionsById[state.activeSessionId];
      const qNum = session?.questionNumbers[session.currentIndex];
      const q = state.bank?.questionsByNumber.get(qNum);
      if (q) toggleOption(q, target.dataset.key);
      break;
    }
    case 'prev-question': {
      const session = state.sessionsById[state.activeSessionId];
      if (session) goToQuestionIndex(session.currentIndex - 1);
      break;
    }
    case 'next-question': {
      const session = state.sessionsById[state.activeSessionId];
      if (session) goToQuestionIndex(session.currentIndex + 1);
      break;
    }
    case 'check-practice': {
      const session = state.sessionsById[state.activeSessionId];
      const qNum = session?.questionNumbers[session.currentIndex];
      if (qNum != null) checkPracticeAnswer(qNum);
      break;
    }
    case 'open-grid':
      state.modal = 'grid';
      renderModal();
      break;
    case 'grid-jump':
      state.modal = null;
      goToQuestionIndex(Number(target.dataset.idx));
      break;
    case 'open-finish-dialog':
      state.modal = 'finish';
      renderModal();
      break;
    case 'finish-test':
      completeCurrentSession();
      break;
    case 'mark-failed':
      applyManualOverride(Number(target.dataset.q), ManualOverride.FORCED_FAILED);
      break;
    case 'mark-correct':
      applyManualOverride(Number(target.dataset.q), ManualOverride.FORCED_CORRECT);
      break;
    case 'summary-filter':
      state.summaryFilter = target.dataset.filter;
      render();
      break;
    case 'toggle-summary-expand': {
      const qNum = Number(target.dataset.q);
      const session = state.sessionsById[state.activeSessionId];
      const q = state.bank?.questionsByNumber.get(qNum);
      if (!session || !q) break;
      const selected = session.answersByQuestion[String(qNum)] || '';
      const autoCorrect = isSelectionCorrect(q, selected);
      const override = state.progressByQuestion[String(qNum)]?.manualOverride || ManualOverride.NONE;
      const effectiveCorrect =
        override === ManualOverride.FORCED_CORRECT
          ? true
          : override === ManualOverride.FORCED_FAILED
            ? false
            : autoCorrect;
      const currentlyExpanded =
        state.expandedSummaryQuestions[qNum] !== undefined
          ? state.expandedSummaryQuestions[qNum]
          : !effectiveCorrect;
      state.expandedSummaryQuestions[qNum] = !currentlyExpanded;
      render();
      break;
    }
    case 'open-report': {
      const qNum = Number(target.dataset.q);
      const q = state.bank?.questionsByNumber.get(qNum);
      if (!q) break;
      state.modal = 'report';
      state.modalPayload = {
        questionNumber: q.number,
        questionTextEn: q.textEn,
        questionTextEs: q.textEs,
        affectedPart: AffectedTranslationPart.BOTH,
        userNote: '',
        editingReportId: null,
        questionObj: q,
      };
      renderModal();
      break;
    }
    case 'edit-report': {
      const rep = state.reportsById[target.dataset.id];
      if (!rep) break;
      state.modal = 'report';
      state.modalPayload = {
        questionNumber: rep.questionNumber,
        questionTextEn: rep.questionTextEn,
        questionTextEs: rep.questionTextEs,
        affectedPart: rep.affectedPart,
        userNote: rep.userNote,
        editingReportId: rep.reportId,
        questionObj: null,
      };
      renderModal();
      break;
    }
    case 'report-part':
      if (state.modalPayload) {
        const noteEl = document.getElementById('report-note-input');
        if (noteEl) state.modalPayload.userNote = noteEl.value;
        state.modalPayload.affectedPart = target.dataset.part;
        renderModal();
      }
      break;
    case 'submit-report':
      if (state.modalPayload) {
        const noteEl = document.getElementById('report-note-input');
        const note = noteEl ? noteEl.value : state.modalPayload.userNote || '';
        saveTranslationReport(
          state.modalPayload.questionObj,
          state.modalPayload.affectedPart,
          note,
          state.modalPayload.editingReportId
        );
      }
      break;
    case 'registry-filter':
      state.registryFilter = target.dataset.filter;
      render();
      break;
    case 'review-report':
      markReportReviewed(target.dataset.id);
      break;
    case 'delete-report':
      deleteReport(target.dataset.id);
      break;
    case 'export-reports': {
      const json = buildTranslationExportJson(Object.values(state.reportsById));
      const blob = new Blob([json], { type: 'application/json;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = 'ace_translation_reports.json';
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      if (navigator.clipboard?.writeText) {
        navigator.clipboard.writeText(json).catch(() => {});
      }
      showToast('Registro exportado (ace_translation_reports.json).');
      break;
    }
    case 'google-sign-in':
      state.authLoading = true;
      state.authError = null;
      renderModal();
      try {
        await signInWithGoogle();
      } catch (err) {
        state.authError = formatAuthErrorEs(err);
      } finally {
        state.authLoading = false;
        renderModal();
      }
      break;
    case 'google-sign-out':
      try {
        await signOutGoogle();
        state.syncStatus = { kind: 'idle', summary: '', timestamp: 0, error: '' };
        state.modal = null;
        render();
      } catch (err) {
        state.authError = err?.message || 'Error al cerrar sesión.';
        renderModal();
      }
      break;
    case 'sync-now':
      await syncWithCloud();
      break;
  }
});

document.addEventListener('change', (e) => {
  const target = e.target;
  const action = target?.dataset?.action;
  if (!action) return;

  if (action === 'cfg-toggle-unanswered') {
    if (target.checked) {
      if (state.config.selectedPool !== PoolType.UNANSWERED_ONLY) {
        state.config.previousPoolBeforeUnanswered = state.config.selectedPool;
      }
      state.config.selectedPool = PoolType.UNANSWERED_ONLY;
    } else {
      state.config.selectedPool = state.config.previousPoolBeforeUnanswered || PoolType.ALL;
    }
    state.config.error = null;
    render();
  } else if (action === 'cfg-shuffle-all') {
    state.config.shuffleAllQuestions = Boolean(target.checked);
    render();
  }
});

document.addEventListener('input', (e) => {
  const target = e.target;
  if (target?.dataset?.action === 'cfg-custom-input') {
    const digits = String(target.value || '').replace(/\D/g, '').slice(0, 3);
    state.config.customCountText = digits;
    // Update start button text dynamically without losing input focus
    const btn = document.querySelector('[data-action="start-configured-test"] span');
    if (btn) {
      const metrics = getComputedMetrics();
      const avail =
        state.config.selectedPool === PoolType.ALL
          ? metrics.eligibleCount
          : state.config.selectedPool === PoolType.FAILED_ONLY
            ? metrics.failedCount
            : metrics.unansweredCount;
      const req = Math.max(1, parseInt(digits, 10) || 1);
      const eff = Math.min(req, Math.max(0, avail));
      btn.textContent = eff > 0 ? `Iniciar (${eff} preguntas)` : 'Sin preguntas disponibles';
    }
  }
});

document.addEventListener('keydown', (e) => {
  if (state.modal) {
    if (e.key === 'Escape') {
      state.modal = null;
      state.modalPayload = null;
      renderModal();
    }
    return;
  }
  if (state.route !== 'test') return;
  const tag = document.activeElement?.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA') return;

  const session = state.sessionsById[state.activeSessionId];
  if (!session) return;
  if (e.key === 'ArrowLeft' && session.currentIndex > 0) {
    goToQuestionIndex(session.currentIndex - 1);
  } else if (e.key === 'ArrowRight' && session.currentIndex < session.questionNumbers.length - 1) {
    goToQuestionIndex(session.currentIndex + 1);
  }
});

// --- Bootstrap ---

async function init() {
  try {
    const [resEn, resEs] = await Promise.all([
      fetch('./data/questions_en.json'),
      fetch('./data/questions_es.json'),
    ]);
    if (!resEn.ok || !resEs.ok) {
      throw new Error('No se pudieron descargar los archivos JSON del banco de preguntas.');
    }
    const [rawEn, rawEs] = await Promise.all([resEn.json(), resEs.json()]);
    state.bank = buildQuestionBank(rawEn, rawEs);
    state.isLoading = false;
    state.loadError = null;
  } catch (err) {
    state.isLoading = false;
    state.loadError =
      window.location.protocol === 'file:'
        ? 'Estás abriendo index.html directamente desde file://. Publícalo en GitHub Pages o ábrelo con un servidor HTTP local (por ejemplo: npx serve docs).'
        : err?.message || 'Error cargando el banco bilingüe ACE.';
  }

  render();

  // Wire Firebase Auth + Firestore real-time sync
  await checkRedirectSignIn();
  subscribeAuthState((user) => {
    const prevUid = state.currentUser?.uid || null;
    state.currentUser = user || null;
    if (user?.uid && user.uid !== prevUid) {
      syncWithCloud();
      attachCloudListeners(user.uid);
    } else if (!user) {
      detachCloudListeners();
      state.syncStatus = { kind: 'idle', summary: '', timestamp: 0, error: '' };
    }
    render();
  });
}

init();
