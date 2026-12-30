import {
  AffectedTranslationPart,
  buildQuestionBank,
  buildTranslationExportJson,
  computeAutomaticOutcomeRecord,
  computeManualOverrideRecord,
  deduplicateExamList,
  DisplayLanguage,
  effectiveStatus,
  extractAvailableTopics,
  filterQuestionsByTopics,
  findMatchingBundledExam,
  isInFailedPool,
  isSelectionCorrect,
  isUnanswered,
  ManualOverride,
  mergeProgressMaps,
  mergeReportsMaps,
  mergeSessionsMaps,
  migrateExamIdInStateMaps,
  normalizeSelection,
  normalizeTopicId,
  parseCommentsJson,
  PART_LABELS_ES,
  POOL_LABELS_ES,
  PoolType,
  progressStorageKey,
  QuestionOutcomeStatus,
  sanitizeExamId,
  SelectionType,
  selectQuestionsForSession,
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

import {
  buildExamBranchName,
  buildPrBundleEntries,
  buildZipBlob,
  submitExamPullRequest,
} from './github-pr.js';

const DEFAULT_EXAM_ID = 'ace';
const GUEST_PROFILE_ID = 'guest';

const STORAGE_KEYS = {
  PROGRESS: 'ace_exam_progress_v1',
  SESSIONS: 'ace_exam_sessions_v1',
  REPORTS: 'ace_exam_reports_v1',
  SELECTED_EXAM: 'exam_prep_selected_exam_v1',
  CUSTOM_EXAMS: 'exam_prep_custom_exams_v1',
  COMMENT_OVERRIDES: 'exam_prep_comment_overrides_v1',
  EXAM_OVERRIDES: 'exam_prep_exam_overrides_v1',
  THEME: 'ace_exam_theme_v1',
  LEGACY_MIGRATED: 'exam_prep_profile_migrated_v2',
};

const IDB_NAME = 'exam_prep_files_db';
const IDB_STORE = 'files';

const appEl = document.getElementById('app');
const modalRoot = document.getElementById('modal-root');
const toastRoot = document.getElementById('toast-root');

function migrateProgressStorage(raw) {
  const out = {};
  for (const [k, v] of Object.entries(raw || {})) {
    if (!v || typeof v !== 'object') continue;
    const examId = String(v.examId || (k.includes('::') ? k.split('::')[0] : DEFAULT_EXAM_ID)).trim() || DEFAULT_EXAM_ID;
    const qNum = Number(v.questionNumber || (k.includes('::') ? k.split('::')[1] : k));
    if (!Number.isFinite(qNum)) continue;
    out[progressStorageKey(examId, qNum)] = {
      ...v,
      examId,
      questionNumber: qNum,
    };
  }
  return out;
}

function migrateSessionsStorage(raw) {
  const out = {};
  for (const [id, s] of Object.entries(raw || {})) {
    if (!s || typeof s !== 'object') continue;
    out[id] = {
      ...s,
      examId: String(s.examId || DEFAULT_EXAM_ID).trim() || DEFAULT_EXAM_ID,
      deferredNumbers: Array.isArray(s.deferredNumbers) ? s.deferredNumbers.map(Number) : [],
    };
  }
  return out;
}

function migrateReportsStorage(raw) {
  const out = {};
  for (const [id, r] of Object.entries(raw || {})) {
    if (!r || typeof r !== 'object') continue;
    out[id] = {
      ...r,
      examId: String(r.examId || DEFAULT_EXAM_ID).trim() || DEFAULT_EXAM_ID,
    };
  }
  return out;
}

const state = {
  isLoading: true,
  loadError: null,

  bundledCatalog: [],
  customExams: loadJsonStorage(STORAGE_KEYS.CUSTOM_EXAMS, []),
  commentOverrides: loadJsonStorage(STORAGE_KEYS.COMMENT_OVERRIDES, {}),
  examOverrides: loadJsonStorage(STORAGE_KEYS.EXAM_OVERRIDES, {}),
  activeProfileId: GUEST_PROFILE_ID,
  selectedExamId: null,
  bank: null,
  commentsByQuestion: new Map(),
  hasImportedCommentsOverride: false,

  // Local + synced store (progressByQuestion keyed by "<examId>::<questionNumber>")
  progressByQuestion: {},
  sessionsById: {},
  reportsById: {},

  // Auth & Sync
  currentUser: null,
  syncStatus: { kind: 'idle', summary: '', timestamp: 0, error: '' },
  unsubscribeCloud: null,

  // Navigation & Screen State ('exams' | 'home' | 'config' | 'test' | 'summary' | 'translations')
  route: 'exams',
  activeSessionId: null,

  // Config Screen State
  config: {
    examId: null,
    selectedPool: PoolType.ALL,
    previousPoolBeforeUnanswered: PoolType.ALL,
    selectedStrategy: SelectionType.RANDOM,
    selectedMode: TestMode.PRACTICE,
    presetCount: 25,
    useCustomCount: false,
    customCountText: '15',
    shuffleAllQuestions: false,
    recentFirst: false,
    randomizeSelection: true,
    selectedTopics: [],
    error: null,
  },

  // On-demand community comments UI state (always collapsed by default)
  commentsUi: {
    expanded: {}, // key: `${scope}_${qNum}` -> boolean
    sort: {}, // key -> 'TOP' | 'ORIGINAL'
    onlyWithChoice: {}, // key -> boolean
    limit: {}, // key -> number
  },

  // Summary Screen State
  summaryFilter: 'ALL', // 'ALL' | 'FAILED' | 'CORRECT' | 'MANUAL'
  expandedSummaryQuestions: {},

  // Registry Screen State
  registryFilter: 'ALL', // 'ALL' | 'OPEN' | 'REVIEWED'

  // Active Modal ('sync' | 'excluded' | 'grid' | 'finish' | 'report' | 'import_exam' | 'import_comments' | 'delete_exam' | 'share_exam_pr' | null)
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
  upload: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="17 8 12 3 7 8"/><line x1="12" x2="12" y1="3" y2="15"/></svg>`,
  edit: `<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 20h9"/><path d="M16.5 3.5a2.12 2.12 0 0 1 3 3L7 19l-4 1 1-4Z"/></svg>`,
  trash: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 6h18"/><path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6"/><path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2"/></svg>`,
  home: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>`,
  sunMoon: `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg>`,
  forum: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/></svg>`,
  thumbUp: `<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M7 10v12"/><path d="M15 5.88 14 10h5.83a2 2 0 0 1 1.92 2.56l-2.33 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.76a2 2 0 0 0 1.79-1.11L12 2a3.13 3.13 0 0 1 3 3.88Z"/></svg>`,
  chevronDown: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m6 9 6 6 6-6"/></svg>`,
  chevronUp: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m18 15-6-6-6 6"/></svg>`,
  school: `<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M22 10v6M2 10l10-5 10 5-10 5z"/><path d="M6 12v5c3 3 9 3 12 0v-5"/></svg>`,
  plus: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12h14"/><path d="M12 5v14"/></svg>`,
  clock: `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/></svg>`,
};

// --- IndexedDB Helpers for Custom Exams & Large comments.json Files ---

function openFilesDb() {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('IndexedDB no disponible'));
      return;
    }
    const req = indexedDB.open(IDB_NAME, 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(IDB_STORE)) {
        db.createObjectStore(IDB_STORE);
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error || new Error('No se pudo abrir IndexedDB'));
  });
}

async function idbGet(key) {
  try {
    const db = await openFilesDb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readonly');
      const store = tx.objectStore(IDB_STORE);
      const req = store.get(key);
      req.onsuccess = () => resolve(req.result ?? null);
      req.onerror = () => reject(req.error);
    });
  } catch {
    return null;
  }
}

async function idbSet(key, value) {
  const db = await openFilesDb();
  return await new Promise((resolve, reject) => {
    const tx = db.transaction(IDB_STORE, 'readwrite');
    const store = tx.objectStore(IDB_STORE);
    store.put(value, key);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error || new Error('Error guardando archivo en el navegador'));
  });
}

async function idbDelete(key) {
  try {
    const db = await openFilesDb();
    return await new Promise((resolve) => {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      tx.objectStore(IDB_STORE).delete(key);
      tx.oncomplete = () => resolve();
      tx.onerror = () => resolve();
    });
  } catch {
    // ignore
  }
}

function fileKey(examId, kind) {
  return `${examId}::${kind}`;
}

// --- Storage & Utility Helpers ---

function loadJsonStorage(key, fallback) {
  try {
    const raw = localStorage.getItem(key);
    return raw ? JSON.parse(raw) : fallback;
  } catch {
    return fallback;
  }
}

function normalizeProfileId(uid) {
  return String(uid || '').trim() || GUEST_PROFILE_ID;
}

function profileStorageKey(baseKey, profileId = state.activeProfileId) {
  return `${baseKey}__${normalizeProfileId(profileId)}`;
}

function loadProfileData(profileId) {
  const pid = normalizeProfileId(profileId);
  return {
    progressByQuestion: migrateProgressStorage(loadJsonStorage(profileStorageKey(STORAGE_KEYS.PROGRESS, pid), {})),
    sessionsById: migrateSessionsStorage(loadJsonStorage(profileStorageKey(STORAGE_KEYS.SESSIONS, pid), {})),
    reportsById: migrateReportsStorage(loadJsonStorage(profileStorageKey(STORAGE_KEYS.REPORTS, pid), {})),
    selectedExamId: localStorage.getItem(profileStorageKey(STORAGE_KEYS.SELECTED_EXAM, pid)) || null,
  };
}

function saveProfileData(profileId, data) {
  const pid = normalizeProfileId(profileId);
  localStorage.setItem(profileStorageKey(STORAGE_KEYS.PROGRESS, pid), JSON.stringify(data.progressByQuestion || {}));
  localStorage.setItem(profileStorageKey(STORAGE_KEYS.SESSIONS, pid), JSON.stringify(data.sessionsById || {}));
  localStorage.setItem(profileStorageKey(STORAGE_KEYS.REPORTS, pid), JSON.stringify(data.reportsById || {}));
  const selKey = profileStorageKey(STORAGE_KEYS.SELECTED_EXAM, pid);
  if (data.selectedExamId) {
    localStorage.setItem(selKey, data.selectedExamId);
  } else {
    localStorage.removeItem(selKey);
  }
}

function listStoredProfileIds() {
  const ids = new Set([GUEST_PROFILE_ID, normalizeProfileId(state.activeProfileId)]);
  const prefixes = [
    `${STORAGE_KEYS.PROGRESS}__`,
    `${STORAGE_KEYS.SESSIONS}__`,
    `${STORAGE_KEYS.REPORTS}__`,
    `${STORAGE_KEYS.SELECTED_EXAM}__`,
  ];
  try {
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (!k) continue;
      for (const prefix of prefixes) {
        if (k.startsWith(prefix)) {
          const suffix = k.slice(prefix.length).trim();
          if (suffix) ids.add(suffix);
        }
      }
    }
  } catch {
    // ignore storage iteration error
  }
  return Array.from(ids);
}

function migrateLegacyFlatStorageOnce(initialProfileId) {
  try {
    if (localStorage.getItem(STORAGE_KEYS.LEGACY_MIGRATED) === '1') return;
    const rawProgress = loadJsonStorage(STORAGE_KEYS.PROGRESS, null);
    const rawSessions = loadJsonStorage(STORAGE_KEYS.SESSIONS, null);
    const rawReports = loadJsonStorage(STORAGE_KEYS.REPORTS, null);
    const rawSelected = localStorage.getItem(STORAGE_KEYS.SELECTED_EXAM);

    const hasLegacy =
      (rawProgress && Object.keys(rawProgress).length > 0) ||
      (rawSessions && Object.keys(rawSessions).length > 0) ||
      (rawReports && Object.keys(rawReports).length > 0) ||
      Boolean(rawSelected);

    if (hasLegacy) {
      const targetPid = normalizeProfileId(initialProfileId);
      const existing = loadProfileData(targetPid);
      const hasExisting =
        Object.keys(existing.progressByQuestion).length > 0 ||
        Object.keys(existing.sessionsById).length > 0 ||
        Object.keys(existing.reportsById).length > 0 ||
        Boolean(existing.selectedExamId);
      if (!hasExisting) {
        saveProfileData(targetPid, {
          progressByQuestion: migrateProgressStorage(rawProgress || {}),
          sessionsById: migrateSessionsStorage(rawSessions || {}),
          reportsById: migrateReportsStorage(rawReports || {}),
          selectedExamId: rawSelected || null,
        });
      }
    }

    localStorage.removeItem(STORAGE_KEYS.PROGRESS);
    localStorage.removeItem(STORAGE_KEYS.SESSIONS);
    localStorage.removeItem(STORAGE_KEYS.REPORTS);
    localStorage.removeItem(STORAGE_KEYS.SELECTED_EXAM);
    localStorage.setItem(STORAGE_KEYS.LEGACY_MIGRATED, '1');
  } catch (err) {
    console.warn('Legacy migration skipped:', err);
  }
}

function saveStorage() {
  try {
    saveProfileData(state.activeProfileId, {
      progressByQuestion: state.progressByQuestion,
      sessionsById: state.sessionsById,
      reportsById: state.reportsById,
      selectedExamId: state.selectedExamId,
    });
    localStorage.setItem(STORAGE_KEYS.CUSTOM_EXAMS, JSON.stringify(state.customExams));
    localStorage.setItem(STORAGE_KEYS.COMMENT_OVERRIDES, JSON.stringify(state.commentOverrides));
    localStorage.setItem(STORAGE_KEYS.EXAM_OVERRIDES, JSON.stringify(state.examOverrides));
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

function getExamOverrides(examId) {
  const raw = state.examOverrides?.[examId] || {};
  return {
    en: Boolean(raw.en),
    es: Boolean(raw.es),
    comments: Boolean(raw.comments || state.commentOverrides?.[examId]),
  };
}

function setExamOverrideFlags(examId, { en, es, comments }) {
  const prev = getExamOverrides(examId);
  const next = {
    en: en !== undefined ? Boolean(en) : prev.en,
    es: es !== undefined ? Boolean(es) : prev.es,
    comments: comments !== undefined ? Boolean(comments) : prev.comments,
  };
  if (next.en || next.es || next.comments) {
    state.examOverrides[examId] = next;
  } else {
    delete state.examOverrides[examId];
  }
  if (next.comments) {
    state.commentOverrides[examId] = true;
  } else {
    delete state.commentOverrides[examId];
  }
}

function getAllExams() {
  return deduplicateExamList(state.bundledCatalog, state.customExams);
}

function getActiveExamEntry() {
  if (!state.selectedExamId) return null;
  return getAllExams().find((e) => e.id === state.selectedExamId) || null;
}

function getExamProgressRecord(examId, questionNumber) {
  return state.progressByQuestion[progressStorageKey(examId, questionNumber)] || null;
}

function getLatestActiveSession(examId = state.selectedExamId) {
  const targetExam = examId || DEFAULT_EXAM_ID;
  const incomplete = Object.values(state.sessionsById).filter(
    (s) => !s.completed && (s.examId || DEFAULT_EXAM_ID) === targetExam
  );
  incomplete.sort((a, b) => Number(b.clientUpdatedAt || 0) - Number(a.clientUpdatedAt || 0));
  return incomplete[0] || null;
}

function getComputedMetrics(examId = state.selectedExamId || DEFAULT_EXAM_ID) {
  const eligible = state.bank?.eligibleQuestions || [];
  let failedCount = 0;
  let masteredCount = 0;
  let unansweredCount = 0;

  for (const q of eligible) {
    const p = getExamProgressRecord(examId, q.number);
    if (isInFailedPool(p)) failedCount++;
    if (effectiveStatus(p) === QuestionOutcomeStatus.CORRECT) masteredCount++;
    if (isUnanswered(p)) unansweredCount++;
  }

  const openReportsCount = Object.values(state.reportsById).filter(
    (r) => (r.examId || DEFAULT_EXAM_ID) === examId && r.status !== TranslationReportStatus.REVIEWED
  ).length;

  return {
    eligibleCount: eligible.length,
    failedCount,
    masteredCount,
    unansweredCount,
    openReportsCount,
  };
}

function getExamHubStats(examId) {
  const recs = Object.values(state.progressByQuestion).filter(
    (r) => (r.examId || DEFAULT_EXAM_ID) === examId
  );
  let mastered = 0;
  let failed = 0;
  let attempted = 0;
  for (const p of recs) {
    if (effectiveStatus(p) === QuestionOutcomeStatus.CORRECT) mastered++;
    if (isInFailedPool(p)) failed++;
    if (!isUnanswered(p)) attempted++;
  }
  const activeSession = getLatestActiveSession(examId);
  return { mastered, failed, attempted, activeSession };
}

// --- Exam & Comments Loading ---

async function loadExamById(examId) {
  const entry = getAllExams().find((e) => e.id === examId);
  if (!entry) {
    throw new Error(`No se encontró el examen '${examId}'.`);
  }

  let rawEn = null;
  let rawEs = [];
  let commentsMap = new Map();
  let hasCommentsOverride = false;
  let hasEnOverride = false;
  let hasEsOverride = false;

  if (entry.isCustom) {
    const qText = await idbGet(fileKey(entry.id, 'questions'));
    if (!qText) throw new Error(`No se encontraron las preguntas guardadas para '${entry.title}'.`);
    rawEn = JSON.parse(qText);
    const esText = await idbGet(fileKey(entry.id, 'questions_es'));
    if (esText) {
      rawEs = JSON.parse(esText);
    }
  } else {
    const resEn = await fetch(entry.questionsPath);
    if (!resEn.ok) throw new Error(`No se pudo descargar ${entry.questionsPath}`);
    const bundledEnText = await resEn.text();
    let localEnText = await idbGet(fileKey(entry.id, 'questions'));
    if (localEnText && localEnText.trim() === bundledEnText.trim()) {
      await idbDelete(fileKey(entry.id, 'questions'));
      localEnText = null;
    }
    if (localEnText) {
      try {
        rawEn = JSON.parse(localEnText);
        hasEnOverride = Array.isArray(rawEn) && rawEn.length > 0;
      } catch {
        hasEnOverride = false;
        rawEn = null;
      }
    }
    if (!rawEn) {
      rawEn = JSON.parse(bundledEnText);
    }

    let bundledEsText = null;
    if (entry.questionsEsPath) {
      try {
        const resEs = await fetch(entry.questionsEsPath);
        if (resEs.ok) {
          bundledEsText = await resEs.text();
        }
      } catch {
        bundledEsText = null;
      }
    }
    let localEsText = await idbGet(fileKey(entry.id, 'questions_es'));
    if (localEsText && bundledEsText && localEsText.trim() === bundledEsText.trim()) {
      await idbDelete(fileKey(entry.id, 'questions_es'));
      localEsText = null;
    }
    if (localEsText) {
      try {
        rawEs = JSON.parse(localEsText);
        hasEsOverride = Array.isArray(rawEs) && rawEs.length > 0;
      } catch {
        hasEsOverride = false;
        rawEs = [];
      }
    } else if (bundledEsText) {
      try {
        rawEs = JSON.parse(bundledEsText);
      } catch {
        rawEs = [];
      }
    }
  }

  let bundledCommentsRawText = null;
  let bundledCommentsMap = new Map();
  if (!entry.isCustom && entry.commentsPath) {
    try {
      const resC = await fetch(entry.commentsPath);
      if (resC.ok) {
        bundledCommentsRawText = await resC.text();
        bundledCommentsMap = parseCommentsJson(bundledCommentsRawText);
      }
    } catch {
      bundledCommentsMap = new Map();
    }
  }

  let localCommentsMap = new Map();
  let overrideCommentsText = await idbGet(fileKey(entry.id, 'comments'));
  if (
    overrideCommentsText &&
    !entry.isCustom &&
    bundledCommentsRawText &&
    overrideCommentsText.trim() === bundledCommentsRawText.trim()
  ) {
    await idbDelete(fileKey(entry.id, 'comments'));
    overrideCommentsText = null;
  }

  if (overrideCommentsText) {
    try {
      localCommentsMap = parseCommentsJson(overrideCommentsText);
      hasCommentsOverride = localCommentsMap.size > 0;
    } catch {
      localCommentsMap = new Map();
      hasCommentsOverride = false;
    }
  }

  setExamOverrideFlags(entry.id, {
    en: entry.isCustom ? false : hasEnOverride,
    es: entry.isCustom ? false : hasEsOverride,
    comments: hasCommentsOverride,
  });

  // Merge local comments over bundled comments by questionNumber so bundled comments are never broken
  commentsMap = new Map(bundledCommentsMap);
  for (const [qNum, list] of localCommentsMap.entries()) {
    commentsMap.set(qNum, list);
  }

  state.selectedExamId = entry.id;
  state.bank = buildQuestionBank(rawEn, rawEs, entry.id);
  state.commentsByQuestion = commentsMap;
  state.hasImportedCommentsOverride = hasCommentsOverride;
  saveStorage();
}

async function reconcileCustomExamsWithCatalog() {
  const bundled = state.bundledCatalog || [];
  if (bundled.length === 0) return;

  let changed = false;
  const remainingCustom = [];

  for (const custom of state.customExams || []) {
    const match = findMatchingBundledExam(custom, bundled);
    if (!match) {
      remainingCustom.push(custom);
      continue;
    }

    changed = true;
    const fromId = custom.id;
    const toId = match.id;

    if (fromId !== toId) {
      const migratedActive = migrateExamIdInStateMaps({
        fromExamId: fromId,
        toExamId: toId,
        progressByQuestion: state.progressByQuestion,
        sessionsById: state.sessionsById,
        reportsById: state.reportsById,
        selectedExamId: state.selectedExamId,
      });
      state.progressByQuestion = migratedActive.progressByQuestion;
      state.sessionsById = migratedActive.sessionsById;
      state.reportsById = migratedActive.reportsById;
      state.selectedExamId = migratedActive.selectedExamId;

      for (const pid of listStoredProfileIds()) {
        if (pid === normalizeProfileId(state.activeProfileId)) continue;
        const pData = loadProfileData(pid);
        const migrated = migrateExamIdInStateMaps({
          fromExamId: fromId,
          toExamId: toId,
          ...pData,
        });
        if (migrated.changed) {
          saveProfileData(pid, migrated);
        }
      }
    }

    await idbDelete(fileKey(fromId, 'questions'));
    await idbDelete(fileKey(fromId, 'questions_es'));

    const localCommentsText = await idbGet(fileKey(fromId, 'comments'));
    let shouldDropLocalComments = Boolean(match.commentsPath && custom.hasCommentsFile);
    if (!shouldDropLocalComments && localCommentsText && match.commentsPath) {
      try {
        const resC = await fetch(match.commentsPath);
        if (resC.ok) {
          const bundledCommentsText = await resC.text();
          if (bundledCommentsText.trim() === localCommentsText.trim()) {
            shouldDropLocalComments = true;
          }
        }
      } catch {
        // keep local override if offline and unverified
      }
    }

    if (shouldDropLocalComments || !localCommentsText) {
      await idbDelete(fileKey(fromId, 'comments'));
      setExamOverrideFlags(fromId, { en: false, es: false, comments: false });
      if (match.commentsPath) {
        setExamOverrideFlags(toId, { comments: false });
      }
    } else if (fromId !== toId) {
      await idbSet(fileKey(toId, 'comments'), localCommentsText);
      await idbDelete(fileKey(fromId, 'comments'));
      setExamOverrideFlags(fromId, { en: false, es: false, comments: false });
      setExamOverrideFlags(toId, { comments: true });
    }
  }

  // Also clean redundant local overrides on bundled exams once their PR merges
  for (const b of bundled) {
    const ov = getExamOverrides(b.id);
    if (b.questionsPath && ov.en) {
      const localEn = await idbGet(fileKey(b.id, 'questions'));
      if (!localEn) {
        setExamOverrideFlags(b.id, { en: false });
        changed = true;
      } else {
        try {
          const resEn = await fetch(b.questionsPath);
          if (resEn.ok && (await resEn.text()).trim() === localEn.trim()) {
            await idbDelete(fileKey(b.id, 'questions'));
            setExamOverrideFlags(b.id, { en: false });
            changed = true;
          }
        } catch {
          // ignore offline
        }
      }
    }
    if (b.questionsEsPath && ov.es) {
      const localEs = await idbGet(fileKey(b.id, 'questions_es'));
      if (!localEs) {
        setExamOverrideFlags(b.id, { es: false });
        changed = true;
      } else {
        try {
          const resEs = await fetch(b.questionsEsPath);
          if (resEs.ok && (await resEs.text()).trim() === localEs.trim()) {
            await idbDelete(fileKey(b.id, 'questions_es'));
            setExamOverrideFlags(b.id, { es: false });
            changed = true;
          }
        } catch {
          // ignore offline
        }
      }
    }
    if (b.commentsPath && ov.comments) {
      const localText = await idbGet(fileKey(b.id, 'comments'));
      if (!localText) {
        setExamOverrideFlags(b.id, { comments: false });
        changed = true;
      } else {
        try {
          const resC = await fetch(b.commentsPath);
          if (resC.ok && (await resC.text()).trim() === localText.trim()) {
            await idbDelete(fileKey(b.id, 'comments'));
            setExamOverrideFlags(b.id, { comments: false });
            changed = true;
          }
        } catch {
          // ignore offline
        }
      }
    }
  }

  if (changed) {
    state.customExams = remainingCustom;
    saveStorage();
  }
}

async function selectAndOpenExam(examId) {
  state.isLoading = true;
  state.loadError = null;
  render();
  try {
    await loadExamById(examId);
    state.isLoading = false;
    state.route = 'home';
  } catch (err) {
    state.isLoading = false;
    state.loadError = err?.message || 'Error al cargar el examen seleccionado.';
  }
  render({ scrollTop: true });
}

function syncPrDraftFieldsFromDom() {
  const p = state.modalPayload;
  if (!p) return;
  const titleEl = document.getElementById('import-exam-title');
  const codeEl = document.getElementById('import-exam-code');
  const provEl = document.getElementById('import-exam-provider');
  const descEl = document.getElementById('import-exam-desc');
  const tokenEl = document.getElementById('pr-token-input');
  const sendPrEl = document.getElementById('inline-send-pr-checkbox');

  if (titleEl) p.title = titleEl.value;
  if (codeEl) p.shortCode = codeEl.value;
  if (provEl) p.provider = provEl.value;
  if (descEl) p.description = descEl.value;
  if (tokenEl) p.githubToken = tokenEl.value;
  if (sendPrEl) p.sendPr = Boolean(sendPrEl.checked);
}

async function handleImportCommentsModalSubmit() {
  const p = state.modalPayload;
  if (!p?.examId) return;
  syncPrDraftFieldsFromDom();

  const includeEn = Boolean(p.questionsEnText);
  const includeEs = Boolean(p.questionsEsText);
  const includeComments = Boolean(p.commentsText);

  p.error = '';
  if (!includeEn && !includeEs && !includeComments) {
    p.error = 'Selecciona al menos un archivo JSON (preguntas EN, preguntas ES y/o comentarios).';
    renderModal();
    return;
  }

  const token = String(p.githubToken || '').trim();
  if (p.sendPr && !token) {
    p.error = 'Introduce tu token personal de GitHub para crear la rama y abrir la PR.';
    renderModal();
    return;
  }

  const entry = getAllExams().find((item) => item.id === p.examId);
  if (!entry) {
    p.error = 'No se encontró el examen seleccionado.';
    renderModal();
    return;
  }

  let parsedCommentsCount = 0;
  try {
    let rawEnForValidation = null;
    let rawEsForValidation = [];

    if (includeEn) {
      rawEnForValidation = JSON.parse(p.questionsEnText);
      if (!Array.isArray(rawEnForValidation) || rawEnForValidation.length === 0) {
        throw new Error('El archivo questions_en.json debe ser un array de preguntas no vacío.');
      }
    }
    if (includeEs) {
      rawEsForValidation = JSON.parse(p.questionsEsText);
      if (!Array.isArray(rawEsForValidation) || rawEsForValidation.length === 0) {
        throw new Error('El archivo questions_es.json debe ser un array de preguntas no vacío.');
      }
    }
    if (includeEn || includeEs) {
      const existingFiles = await readExamFilesForPr(entry);
      const effectiveRawEn = rawEnForValidation || JSON.parse(existingFiles.questionsJson);
      const effectiveRawEs = includeEs
        ? rawEsForValidation
        : existingFiles.questionsEsJson
          ? JSON.parse(existingFiles.questionsEsJson)
          : [];
      const bankCheck = buildQuestionBank(effectiveRawEn, effectiveRawEs, entry.id);
      if (bankCheck.eligibleQuestions.length === 0) {
        throw new Error('El archivo de preguntas no contiene preguntas válidas elegibles.');
      }
    }
    if (includeComments) {
      const parsed = parseCommentsJson(p.commentsText);
      if (parsed.size === 0) {
        throw new Error('El archivo comments.json no contiene comentarios válidos.');
      }
      parsedCommentsCount = parsed.size;
    }
  } catch (err) {
    p.error = err?.message || 'El formato de alguno de los archivos JSON no es válido.';
    renderModal();
    return;
  }

  const updatedParts = [
    includeEn ? 'EN' : null,
    includeEs ? 'ES' : null,
    includeComments ? `comentarios (${parsedCommentsCount} preg.)` : null,
  ].filter(Boolean).join(' + ');

  try {
    if (includeEn) {
      await idbSet(fileKey(p.examId, 'questions'), p.questionsEnText);
    }
    if (includeEs) {
      await idbSet(fileKey(p.examId, 'questions_es'), p.questionsEsText);
    }
    if (includeComments) {
      await idbSet(fileKey(p.examId, 'comments'), p.commentsText);
    }

    const custom = state.customExams.find((c) => c.id === p.examId);
    if (custom) {
      if (includeEs) {
        custom.secondaryLanguage = 'ES';
        custom.questionsEsPath = 'idb://questions_es';
      }
      if (includeComments) {
        custom.hasCommentsFile = true;
        custom.commentsPath = 'idb://comments';
      }
    }
    setExamOverrideFlags(p.examId, {
      en: entry.isCustom ? false : includeEn ? true : undefined,
      es: entry.isCustom ? false : includeEs ? true : undefined,
      comments: includeComments ? true : undefined,
    });
    saveStorage();

    if (state.selectedExamId === p.examId) {
      await loadExamById(p.examId);
    }

    if (!p.sendPr) {
      state.modal = null;
      state.modalPayload = null;
      render();
      showToast(`Actualización (${updatedParts}) guardada solo en local en este navegador.`);
      return;
    }

    p.submitting = true;
    p.error = '';
    p.statusText = 'Preparando archivos actualizados…';
    p.result = null;
    renderModal();

    const updatedEntry = getAllExams().find((item) => item.id === p.examId) || entry;
    const files = await readExamFilesForPr(updatedEntry);
    const autoBranch = buildExamBranchName(updatedEntry.title || updatedEntry.id, {
      includeQuestionsEn: includeEn,
      includeQuestionsEs: includeEs,
      includeComments: includeComments,
    });
    const result = await submitExamPullRequest({
      entry: {
        ...updatedEntry,
        hasImportedCommentsOverride: getExamOverrides(updatedEntry.id).comments,
      },
      files,
      branchNameInput: autoBranch,
      isNewExam: false,
      includeEn,
      includeEs,
      includeComments,
      githubToken: token,
      onStatus: (msg) => {
        if (state.modal === 'import_comments' && state.modalPayload) {
          state.modalPayload.statusText = msg;
          renderModalOnlyIfOpen();
        }
      },
    });
    p.submitting = false;
    p.statusText = '';
    p.result = result;
    showToast(`PR #${result.pullRequestNumber} creada en rama '${result.branchName}'.`);
    render();
  } catch (err) {
    p.submitting = false;
    p.statusText = '';
    p.error = p.sendPr
      ? `Actualización (${updatedParts}) guardada en local, pero falló la PR: ${err?.message || 'revisa tu token de GitHub.'}`
      : err?.message || 'No se pudieron guardar los archivos actualizados.';
    render();
  }
}

async function clearLocalCommentsOverride(examId) {
  const entry = getAllExams().find((e) => e.id === examId);
  await idbDelete(fileKey(examId, 'comments'));
  if (entry && !entry.isCustom) {
    await idbDelete(fileKey(examId, 'questions'));
    await idbDelete(fileKey(examId, 'questions_es'));
    setExamOverrideFlags(examId, { en: false, es: false, comments: false });
  } else {
    setExamOverrideFlags(examId, { comments: false });
    const custom = state.customExams.find((c) => c.id === examId);
    if (custom) {
      custom.hasCommentsFile = false;
      custom.commentsPath = null;
    }
  }
  saveStorage();
  if (state.selectedExamId === examId) {
    await loadExamById(examId);
  }
  showToast(entry && !entry.isCustom ? 'Cambios locales eliminados.' : 'Comentarios locales eliminados.');
  render();
}

async function handleImportCustomExamSubmit() {
  const p = state.modalPayload || {};
  syncPrDraftFieldsFromDom();

  const title = (p.title || '').trim();
  const shortCodeRaw = (p.shortCode || '').trim().toUpperCase().slice(0, 8);
  const provider = (p.provider || 'Personalizado').trim() || 'Personalizado';
  const description = (p.description || '').trim();
  const token = String(p.githubToken || '').trim();

  p.error = '';
  if (!title) {
    p.error = 'Escribe un nombre para el examen.';
    renderModal();
    return;
  }
  if (!p.questionsText) {
    p.error = 'Selecciona el archivo questions.json.';
    renderModal();
    return;
  }
  if (p.sendPr && !token) {
    p.error = 'Introduce tu token personal de GitHub para crear la rama y abrir la PR.';
    renderModal();
    return;
  }

  try {
    const rawEn = JSON.parse(p.questionsText);
    if (!Array.isArray(rawEn) || rawEn.length === 0) {
      throw new Error('El archivo questions.json debe ser un array de preguntas no vacío.');
    }
    let rawEs = [];
    if (p.questionsEsText) {
      rawEs = JSON.parse(p.questionsEsText);
      if (!Array.isArray(rawEs)) {
        throw new Error('El archivo questions_es.json debe ser un array JSON.');
      }
    }
    if (p.commentsText) {
      parseCommentsJson(p.commentsText);
    }

    const shortCode = shortCodeRaw || title.slice(0, 4).toUpperCase();
    const baseId = sanitizeExamId(shortCode || title);
    const existingIds = new Set(getAllExams().map((e) => e.id));
    let candidateId = baseId;
    let suffix = 2;
    while (existingIds.has(candidateId)) {
      candidateId = `${baseId.slice(0, 34)}_${suffix}`;
      suffix++;
    }

    const summary = buildQuestionBank(rawEn, rawEs, candidateId);
    if (summary.eligibleQuestions.length === 0) {
      throw new Error('No hay preguntas válidas en el archivo seleccionado.');
    }

    await idbSet(fileKey(candidateId, 'questions'), p.questionsText);
    if (p.questionsEsText) {
      await idbSet(fileKey(candidateId, 'questions_es'), p.questionsEsText);
    }
    if (p.commentsText) {
      await idbSet(fileKey(candidateId, 'comments'), p.commentsText);
      state.commentOverrides[candidateId] = true;
    }

    const newEntry = {
      id: candidateId,
      shortCode,
      title,
      provider,
      description: description || `Banco importado con ${summary.eligibleQuestions.length} preguntas válidas.`,
      primaryLanguage: 'EN',
      secondaryLanguage: summary.hasSpanishTranslation ? 'ES' : null,
      questionsPath: '',
      questionsEsPath: summary.hasSpanishTranslation ? 'idb://questions_es' : null,
      commentsPath: p.commentsText ? 'idb://comments' : null,
      isCustom: true,
      hasCommentsFile: Boolean(p.commentsText),
    };

    state.customExams.push(newEntry);
    saveStorage();

    if (!p.sendPr) {
      state.modal = null;
      state.modalPayload = null;
      await selectAndOpenExam(candidateId);
      showToast(`Examen '${title}' importado solo en local. Solo se verá en este navegador.`);
      return;
    }

    await loadExamById(candidateId);
    p.importedExamId = candidateId;
    p.submitting = true;
    p.error = '';
    p.statusText = 'Preparando archivos del examen…';
    p.result = null;
    renderModal();

    const autoBranch = buildExamBranchName(title || candidateId, { commentsOnly: false });
    const result = await submitExamPullRequest({
      entry: newEntry,
      files: {
        questionsJson: p.questionsText,
        questionsEsJson: p.questionsEsText || null,
        commentsJson: p.commentsText || null,
      },
      branchNameInput: autoBranch,
      isNewExam: true,
      includeEn: true,
      includeEs: Boolean(p.questionsEsText),
      includeComments: Boolean(p.commentsText),
      githubToken: token,
      onStatus: (msg) => {
        if (state.modal === 'import_exam' && state.modalPayload) {
          state.modalPayload.statusText = msg;
          renderModalOnlyIfOpen();
        }
      },
    });
    p.submitting = false;
    p.statusText = '';
    p.result = result;
    showToast(`PR #${result.pullRequestNumber} creada en rama '${result.branchName}'.`);
    render();
  } catch (err) {
    if (p.importedExamId) {
      p.submitting = false;
      p.statusText = '';
      p.error = `El examen se guardó en local, pero falló el envío de la PR: ${err?.message || 'revisa tu token de GitHub.'}`;
      render();
    } else {
      p.error = err?.message || 'No se pudo importar el examen.';
      renderModal();
    }
  }
}

async function deleteCustomExam(examId) {
  state.customExams = state.customExams.filter((e) => e.id !== examId);
  setExamOverrideFlags(examId, { en: false, es: false, comments: false });
  await idbDelete(fileKey(examId, 'questions'));
  await idbDelete(fileKey(examId, 'questions_es'));
  await idbDelete(fileKey(examId, 'comments'));

  if (state.selectedExamId === examId) {
    state.selectedExamId = null;
    state.bank = null;
    state.commentsByQuestion = new Map();
    state.hasImportedCommentsOverride = false;
    state.activeSessionId = null;
    state.route = 'exams';
  }
  saveStorage();
  state.modal = null;
  state.modalPayload = null;
  showToast('Examen personalizado eliminado.');
  render();
}

async function readExamFilesForPr(entry) {
  let questionsJson = '';
  let questionsEsJson = null;
  let commentsJson = null;

  const localQuestions = await idbGet(fileKey(entry.id, 'questions'));
  if (localQuestions) {
    questionsJson = localQuestions;
  } else if (entry.isCustom) {
    throw new Error(`No se encontró questions.json guardado para '${entry.title}'.`);
  } else {
    const resEn = await fetch(entry.questionsPath);
    if (!resEn.ok) throw new Error(`No se pudo leer ${entry.questionsPath}`);
    questionsJson = await resEn.text();
  }

  const localQuestionsEs = await idbGet(fileKey(entry.id, 'questions_es'));
  if (localQuestionsEs) {
    questionsEsJson = localQuestionsEs;
  } else if (!entry.isCustom && entry.questionsEsPath) {
    try {
      const resEs = await fetch(entry.questionsEsPath);
      if (resEs.ok) questionsEsJson = await resEs.text();
    } catch {
      questionsEsJson = null;
    }
  }

  const localComments = await idbGet(fileKey(entry.id, 'comments'));
  if (localComments) {
    commentsJson = localComments;
  } else if (!entry.isCustom && entry.commentsPath) {
    try {
      const resC = await fetch(entry.commentsPath);
      if (resC.ok) commentsJson = await resC.text();
    } catch {
      commentsJson = null;
    }
  }

  return { questionsJson, questionsEsJson, commentsJson };
}

function getSharePrFlags(entry) {
  const ov = getExamOverrides(entry.id);
  if (entry.isCustom) {
    return {
      isNewExam: true,
      includeEn: true,
      includeEs: Boolean(entry.questionsEsPath || entry.secondaryLanguage || ov.es),
      includeComments: Boolean(entry.commentsPath || entry.hasCommentsFile || ov.comments),
    };
  }
  const hasAny = ov.en || ov.es || ov.comments;
  return {
    isNewExam: false,
    includeEn: hasAny ? ov.en : false,
    includeEs: hasAny ? ov.es : false,
    includeComments: hasAny ? ov.comments : true,
  };
}

function getSharePrBranchName(entry) {
  const flags = getSharePrFlags(entry);
  const seed = entry.title || entry.id || 'examen';
  if (flags.isNewExam) {
    return buildExamBranchName(seed, { commentsOnly: false });
  }
  return buildExamBranchName(seed, {
    includeQuestionsEn: flags.includeEn,
    includeQuestionsEs: flags.includeEs,
    includeComments: flags.includeComments,
  });
}

async function handleSubmitExamPr() {
  const p = state.modalPayload;
  if (!p?.entry) return;
  const tokenEl = document.getElementById('pr-token-input');
  const token = (tokenEl?.value || '').trim();

  if (!token) {
    p.error = 'Introduce tu token personal de GitHub para crear la rama y abrir la PR.';
    renderModal();
    return;
  }

  p.submitting = true;
  p.error = '';
  p.statusText = 'Preparando archivos del examen…';
  p.result = null;
  renderModal();

  try {
    const flags = getSharePrFlags(p.entry);
    const autoBranch = getSharePrBranchName(p.entry);
    const files = await readExamFilesForPr(p.entry);
    const result = await submitExamPullRequest({
      entry: {
        ...p.entry,
        hasImportedCommentsOverride: getExamOverrides(p.entry.id).comments,
      },
      files,
      branchNameInput: autoBranch,
      isNewExam: flags.isNewExam,
      includeEn: flags.includeEn,
      includeEs: flags.includeEs,
      includeComments: flags.includeComments,
      githubToken: token,
      onStatus: (msg) => {
        if (state.modal === 'share_exam_pr' && state.modalPayload) {
          state.modalPayload.statusText = msg;
          renderModalOnlyIfOpen();
        }
      },
    });
    p.submitting = false;
    p.statusText = '';
    p.result = result;
    showToast(`PR #${result.pullRequestNumber} creada en rama '${result.branchName}'.`);
    renderModal();
  } catch (err) {
    p.submitting = false;
    p.statusText = '';
    p.error = err?.message || 'No se pudo crear la rama o la Pull Request en GitHub.';
    renderModal();
  }
}

async function handleDownloadPrZip() {
  const p = state.modalPayload;
  if (!p?.entry) return;
  const flags = getSharePrFlags(p.entry);
  const cleanBranch = getSharePrBranchName(p.entry);

  try {
    const files = await readExamFilesForPr(p.entry);
    let bundledCatalogText = JSON.stringify(state.bundledCatalog || [], null, 2);
    try {
      const res = await fetch('./exams/catalog.json');
      if (res.ok) bundledCatalogText = await res.text();
    } catch {
      // fallback to loaded state.bundledCatalog
    }

    const entries = buildPrBundleEntries({
      entry: {
        ...p.entry,
        hasImportedCommentsOverride: getExamOverrides(p.entry.id).comments,
      },
      files,
      branchName: cleanBranch,
      bundledCatalogText,
      includeEn: flags.includeEn,
      includeEs: flags.includeEs,
      includeComments: flags.includeComments,
    });
    const blob = buildZipBlob(entries);
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${p.entry.id}_pr_bundle.zip`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
    showToast(`ZIP listo para rama '${cleanBranch}'.`);
  } catch (err) {
    p.error = err?.message || 'No se pudo generar el ZIP para la Pull Request.';
    renderModal();
  }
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
  const examId = state.selectedExamId || state.bank?.examId || DEFAULT_EXAM_ID;
  state.config.error = null;
  if (state.config.examId !== examId) {
    state.config.examId = examId;
    state.config.selectedTopics = [];
  }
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
    if (presetRandom) state.config.randomizeSelection = true;
  } else {
    state.config.selectedStrategy = SelectionType.RANDOM;
    state.config.randomizeSelection = true;
  }
  state.route = 'config';
  render({ scrollTop: true });
}

function getPoolQuestions(examId, poolType) {
  const eligible = state.bank?.eligibleQuestions || [];
  if (poolType === PoolType.ALL) return eligible;
  if (poolType === PoolType.FAILED_ONLY) {
    return eligible.filter((q) => isInFailedPool(getExamProgressRecord(examId, q.number)));
  }
  if (poolType === PoolType.UNANSWERED_ONLY) {
    return eligible.filter((q) => isUnanswered(getExamProgressRecord(examId, q.number)));
  }
  return eligible;
}

function getConfigTopicContext(examId) {
  const eligible = state.bank?.eligibleQuestions || [];
  const availableTopics = extractAvailableTopics(eligible);
  const canFilterTopics = availableTopics.length > 1;
  const activeSelected = canFilterTopics
    ? (state.config.selectedTopics || []).filter((t) => availableTopics.includes(t))
    : [];
  const poolQuestions = getPoolQuestions(examId, state.config.selectedPool);
  const topicCounts = {};
  for (const t of availableTopics) topicCounts[t] = 0;
  for (const q of poolQuestions) {
    const t = normalizeTopicId(q?.topic);
    topicCounts[t] = (topicCounts[t] || 0) + 1;
  }
  const candidatePool = canFilterTopics
    ? filterQuestionsByTopics(poolQuestions, activeSelected)
    : poolQuestions;
  return { availableTopics, canFilterTopics, activeSelected, poolQuestions, topicCounts, candidatePool };
}

function createAndStartTest() {
  if (!state.bank) return;
  const examId = state.selectedExamId || state.bank.examId || DEFAULT_EXAM_ID;
  const {
    selectedPool,
    selectedStrategy,
    selectedMode,
    useCustomCount,
    customCountText,
    presetCount,
    shuffleAllQuestions,
    recentFirst,
    randomizeSelection,
  } = state.config;
  const { candidatePool, activeSelected } = getConfigTopicContext(examId);

  if (candidatePool.length === 0) {
    state.config.error =
      activeSelected.length > 0
        ? 'No hay preguntas disponibles para los topics y el filtro seleccionados.'
        : selectedPool === PoolType.FAILED_ONLY
          ? 'No hay preguntas falladas en tu historial todavía.'
          : selectedPool === PoolType.UNANSWERED_ONLY
            ? 'Ya has contestado todas las preguntas del banco (OK o KO).'
            : 'No hay preguntas disponibles.';
    render();
    return;
  }

  const parsedCustom = Math.max(1, parseInt(customCountText, 10) || 1);
  const requestedCount = useCustomCount ? parsedCustom : presetCount;

  const selectedQuestions = selectQuestionsForSession({
    candidatePool,
    selectionType: selectedStrategy,
    requestedCount,
    shuffleAllQuestions,
    recentFirst,
    randomizeSelection,
  });

  const now = Date.now();
  // Close older incomplete sessions for THIS exam locally & remotely
  for (const sess of Object.values(state.sessionsById)) {
    if (!sess.completed && (sess.examId || DEFAULT_EXAM_ID) === examId) {
      const closed = { ...sess, completed: true, clientUpdatedAt: now };
      state.sessionsById[sess.sessionId] = closed;
      pushSessionInBackground(closed);
    }
  }

  const prefix = examId === DEFAULT_EXAM_ID ? 'sess' : `sess_${examId}`;
  const sessionId = generateId(prefix, 16);
  const newSession = {
    sessionId,
    examId,
    mode: selectedMode,
    poolType: selectedPool,
    selectionType: selectedStrategy,
    questionNumbers: selectedQuestions.map((q) => q.number),
    currentIndex: 0,
    answersByQuestion: {},
    revealedNumbers: [],
    deferredNumbers: [],
    displayLanguage: DisplayLanguage.EN,
    completed: false,
    createdAt: now,
    clientUpdatedAt: now,
  };

  state.sessionsById[sessionId] = newSession;
  // Reset comments collapsed state for new test
  state.commentsUi.expanded = {};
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

function getSessionDeferredCount(session, questions) {
  if (!session) return 0;
  const deferredSet = new Set(session.deferredNumbers || []);
  const revealedSet = new Set(session.revealedNumbers || []);
  const list = questions || (session.questionNumbers || []).map((n) => state.bank?.questionsByNumber.get(n)).filter(Boolean);
  return list.filter((q) => {
    const isRevealedPractice = session.mode === TestMode.PRACTICE && revealedSet.has(q.number);
    return !isRevealedPractice && deferredSet.has(q.number);
  }).length;
}

function getQuestionMapStatus(session, question, examId) {
  const ans = session.answersByQuestion?.[String(question.number)] || '';
  const ansSet = selectionToSet(ans);
  const isComplete = ansSet.size >= question.requiredSelectionCount;
  const isDeferred = (session.deferredNumbers || []).includes(question.number);
  const isRevealed = (session.revealedNumbers || []).includes(question.number);
  const override = getExamProgressRecord(examId, question.number)?.manualOverride || ManualOverride.NONE;
  const effectiveCorrect =
    override === ManualOverride.FORCED_CORRECT
      ? true
      : override === ManualOverride.FORCED_FAILED
        ? false
        : isSelectionCorrect(question, ans);

  if (session.mode === TestMode.PRACTICE) {
    if (isRevealed && effectiveCorrect) return 'correct';
    if (isRevealed && !effectiveCorrect) return 'wrong';
    if (isDeferred || Boolean(ans)) return 'deferred';
    return 'unseen';
  }
  if (isDeferred) return 'deferred';
  if (isComplete && effectiveCorrect) return 'correct';
  if (isComplete && !effectiveCorrect) return 'wrong';
  if (Boolean(ans)) return 'deferred';
  return 'unseen';
}

function goNextQuestion() {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || !session.questionNumbers.length) return;
  if (session.currentIndex >= session.questionNumbers.length - 1) return;
  const qNum = session.questionNumbers[session.currentIndex];
  const question = state.bank?.questionsByNumber.get(qNum);
  const nextIndex = session.currentIndex + 1;
  const isRevealed = (session.revealedNumbers || []).includes(qNum);
  let shouldDefer = false;
  if (question) {
    if (session.mode === TestMode.PRACTICE) {
      shouldDefer = !isRevealed;
    } else {
      const selectedSet = selectionToSet(session.answersByQuestion?.[String(qNum)] || '');
      shouldDefer = selectedSet.size < question.requiredSelectionCount;
    }
  }
  if (shouldDefer) {
    deferSessionQuestion(qNum, nextIndex);
  } else {
    goToQuestionIndex(nextIndex);
  }
}

function deferSessionQuestion(questionNumber, advanceToIndex = null) {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || session.completed || !session.questionNumbers.length) return;
  const revealedSet = new Set(session.revealedNumbers || []);
  const deferredSet = new Set(session.deferredNumbers || []);
  let changed = false;
  if (session.mode !== TestMode.PRACTICE || !revealedSet.has(questionNumber)) {
    if (!deferredSet.has(questionNumber)) {
      deferredSet.add(questionNumber);
      changed = true;
    }
  }
  const targetIndex =
    advanceToIndex === null
      ? session.currentIndex
      : Math.max(0, Math.min(advanceToIndex, session.questionNumbers.length - 1));
  if (!changed && targetIndex === session.currentIndex) return;
  const updated = {
    ...session,
    deferredNumbers: Array.from(deferredSet).sort((a, b) => a - b),
    currentIndex: targetIndex,
    clientUpdatedAt: Date.now(),
  };
  state.sessionsById[session.sessionId] = updated;
  saveStorage();
  pushSessionInBackground(updated);
  if (advanceToIndex === null) {
    showToast(`Pregunta #${questionNumber} marcada para responder más tarde.`);
  }
  render({ scrollTop: targetIndex !== session.currentIndex });
}

function unmarkDeferredQuestion(questionNumber) {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || session.completed) return;
  const deferredSet = new Set(session.deferredNumbers || []);
  if (!deferredSet.delete(questionNumber)) return;
  const updated = {
    ...session,
    deferredNumbers: Array.from(deferredSet).sort((a, b) => a - b),
    clientUpdatedAt: Date.now(),
  };
  state.sessionsById[session.sessionId] = updated;
  saveStorage();
  pushSessionInBackground(updated);
  showToast(`Pregunta #${questionNumber} quitada de responder más tarde.`);
  render();
}

function checkPracticeAnswer(questionNumber) {
  const session = state.sessionsById[state.activeSessionId];
  const question = state.bank?.questionsByNumber.get(questionNumber);
  if (!session || !question) return;

  const examId = session.examId || state.selectedExamId || DEFAULT_EXAM_ID;
  const now = Date.now();
  const revealedSet = new Set(session.revealedNumbers || []);
  const deferredSet = new Set(session.deferredNumbers || []);
  const alreadyRevealed = revealedSet.has(questionNumber);
  revealedSet.add(questionNumber);
  deferredSet.delete(questionNumber);

  // Ensure comments remain strictly collapsed when checking a question
  state.commentsUi.expanded[`practice_${questionNumber}`] = false;

  const updatedSession = {
    ...session,
    revealedNumbers: Array.from(revealedSet).sort((a, b) => a - b),
    deferredNumbers: Array.from(deferredSet).sort((a, b) => a - b),
    clientUpdatedAt: now,
  };
  state.sessionsById[session.sessionId] = updatedSession;
  if (!updatedSession.completed) {
    pushSessionInBackground(updatedSession);
  }

  if (!alreadyRevealed) {
    const selected = session.answersByQuestion[String(questionNumber)];
    const isCorrect = isSelectionCorrect(question, selected);
    const key = progressStorageKey(examId, questionNumber);
    const existing = state.progressByQuestion[key] || null;
    const updatedProgress = computeAutomaticOutcomeRecord(questionNumber, existing, isCorrect, now, examId);
    state.progressByQuestion[key] = updatedProgress;
    pushProgressInBackground(updatedProgress);
  }

  saveStorage();
  render();
}

function completeCurrentSession() {
  const session = state.sessionsById[state.activeSessionId];
  if (!session || session.completed) return;

  const examId = session.examId || state.selectedExamId || DEFAULT_EXAM_ID;
  const now = Date.now();
  const revealedSet = new Set(session.revealedNumbers || []);

  if (state.bank && state.bank.examId === examId) {
    for (const qNum of session.questionNumbers) {
      if (revealedSet.has(qNum)) continue;
      const question = state.bank.questionsByNumber.get(qNum);
      if (!question) continue;
      const selected = session.answersByQuestion[String(qNum)];
      if (!selected) continue;
      const isCorrect = isSelectionCorrect(question, selected);
      const key = progressStorageKey(examId, qNum);
      const existing = state.progressByQuestion[key] || null;
      const updatedProgress = computeAutomaticOutcomeRecord(qNum, existing, isCorrect, now, examId);
      state.progressByQuestion[key] = updatedProgress;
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
  state.commentsUi.expanded = {};
  state.route = 'summary';
  state.modal = null;
  render({ scrollTop: true });
}

function applyManualOverride(questionNumber, override) {
  const session = state.sessionsById[state.activeSessionId];
  const examId = session?.examId || state.selectedExamId || DEFAULT_EXAM_ID;
  const now = Date.now();
  const key = progressStorageKey(examId, questionNumber);
  const existing = state.progressByQuestion[key] || null;
  const updated = computeManualOverrideRecord(questionNumber, existing, override, now, examId);
  state.progressByQuestion[key] = updated;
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
  const session = state.sessionsById[state.activeSessionId];
  const examId = session?.examId || state.selectedExamId || DEFAULT_EXAM_ID;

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
    const prefix = examId === DEFAULT_EXAM_ID ? `tr_${question.number}` : `tr_${examId}_${question.number}`;
    const reportId = generateId(prefix, 10);
    const optionsEn = question.choices.map((c) => `${c.key}: ${c.textEn}`).join('\n');
    const optionsEs = question.choices.map((c) => `${c.key}: ${c.textEs}`).join('\n');
    const entity = {
      reportId,
      examId,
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

function renderLanguageToggle(selectedLanguage, hasSpanishTranslation = true) {
  if (!hasSpanishTranslation) {
    return `
      <div class="lang-pill" aria-label="Idioma principal inglés">
        <span class="lang-pill-btn active" style="cursor:default;display:inline-flex;align-items:center;">EN</span>
      </div>
    `;
  }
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
      ${rowsHtml || '<span style="font-size:12.5px;color:var(--on-surface-variant);">Respuesta verificada del banco: ' + escapeHtml(question.primaryWinnerAnswer) + '</span>'}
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

// CRITICAL: Collapsed by default, rendered ONLY after answering/checking a question.
function renderCommunityCommentsSection(questionNumber, scopePrefix) {
  const key = `${scopePrefix}_${questionNumber}`;
  const isExpanded = Boolean(state.commentsUi.expanded[key]);
  const sortMode = state.commentsUi.sort[key] || 'TOP';
  const onlyWithChoice = Boolean(state.commentsUi.onlyWithChoice[key]);
  const visibleLimit = state.commentsUi.limit[key] || 15;

  const comments = state.commentsByQuestion.get(questionNumber) || [];
  const hasAnyChoice = comments.some((c) => c.selectedAnswers && c.selectedAnswers.length > 0);

  let bodyHtml = '';
  if (isExpanded) {
    if (comments.length === 0) {
      bodyHtml = `
        <div class="notice-box surface">
          <span>No hay comentarios cargados en <code>comments.json</code> para la pregunta #${questionNumber}. Puedes añadir tu archivo JSON desde el panel del examen o en el selector de exámenes.</span>
        </div>
      `;
    } else {
      const filtered = onlyWithChoice
        ? comments.filter((c) => c.selectedAnswers && c.selectedAnswers.length > 0)
        : comments;
      const ordered =
        sortMode === 'TOP'
          ? [...filtered].sort((a, b) => Number(b.upvotesCount || 0) - Number(a.upvotesCount || 0))
          : filtered;
      const slice = ordered.slice(0, visibleLimit);

      const controlsHtml = `
        <div class="chip-row">
          <button type="button" class="filter-chip ${sortMode === 'TOP' ? 'selected' : ''}" data-action="comments-sort" data-ckey="${escapeHtml(key)}" data-sort="TOP">Más votados</button>
          <button type="button" class="filter-chip ${sortMode === 'ORIGINAL' ? 'selected' : ''}" data-action="comments-sort" data-ckey="${escapeHtml(key)}" data-sort="ORIGINAL">Orden original</button>
          ${hasAnyChoice
            ? `<button type="button" class="filter-chip ${onlyWithChoice ? 'selected' : ''}" data-action="comments-filter-choice" data-ckey="${escapeHtml(key)}">Con letra elegida</button>`
            : ''}
        </div>
      `;

      const cardsHtml =
        slice.length === 0
          ? `<p style="margin:0;font-size:13px;color:var(--on-surface-variant);">Ningún comentario coincide con el filtro actual.</p>`
          : slice
              .map(
                (c) => `
              <article class="comment-card ${c.isReply ? 'is-reply' : ''}">
                <div class="comment-header">
                  <div>
                    <div style="display:flex;align-items:center;gap:6px;flex-wrap:wrap;">
                      <span class="comment-author">${escapeHtml(c.author)}</span>
                      ${c.isReply ? '<span class="tag-chip tag-neutral" style="padding:2px 6px;font-size:11px;">Respuesta</span>' : ''}
                    </div>
                    ${c.date ? `<div class="comment-date">${escapeHtml(c.date)}</div>` : ''}
                  </div>
                  <div class="comment-badges">
                    ${c.selectedAnswers?.length
                      ? `<span class="tag-chip tag-secondary mono-badge" style="padding:3px 7px;font-size:11px;">Eligió ${escapeHtml(c.selectedAnswers.join(''))}</span>`
                      : ''}
                    ${c.upvotesCount > 0
                      ? `<span class="upvote-pill">${ICONS.thumbUp}<span>${c.upvotesCount}</span></span>`
                      : ''}
                  </div>
                </div>
                <p class="comment-body">${escapeHtml(c.text)}</p>
              </article>
            `
              )
              .join('');

      const remaining = ordered.length - slice.length;
      const moreBtnHtml =
        remaining > 0
          ? `<button type="button" class="btn btn-outlined btn-full" data-action="comments-more" data-ckey="${escapeHtml(key)}">Mostrar más comentarios (${remaining} restantes)</button>`
          : '';

      bodyHtml = `
        ${controlsHtml}
        <div class="comments-list">${cardsHtml}</div>
        ${moreBtnHtml}
      `;
    }
  }

  return `
    <div class="comments-section">
      <button type="button" class="btn btn-outlined btn-full comments-toggle-btn" data-action="toggle-comments" data-ckey="${escapeHtml(key)}">
        <span class="comments-toggle-left">
          ${ICONS.forum}
          <span>${isExpanded ? `Ocultar comentarios (${comments.length})` : `Ver comentarios (${comments.length})`}</span>
        </span>
        <span>${isExpanded ? ICONS.chevronUp : ICONS.chevronDown}</span>
      </button>
      ${bodyHtml}
    </div>
  `;
}

function renderAutoBranchPreviewHtml(autoBranchName) {
  return `
    <div class="notice-box surface" style="flex-direction:column;gap:4px;">
      <div style="font-size:12px;font-weight:600;color:var(--on-surface-variant);">Rama automática</div>
      <div style="font-size:13px;">
        ${autoBranchName
          ? `<code id="pr-branch-preview-code">${escapeHtml(autoBranchName)}</code> → <code>main</code>`
          : `<span id="pr-branch-preview-code" style="color:var(--on-surface-variant);">Selecciona al menos un archivo JSON para generar la rama</span>`}
      </div>
      <div style="font-size:11.5px;color:var(--on-surface-variant);">
        Se comprobará en GitHub si esa rama ya existe para añadir un secuencial (<code>-2</code>, <code>-3</code>…) si es necesario.
      </div>
    </div>
  `;
}

function renderPatPrivacyNoticeHtml() {
  return `
    <div class="notice-box primary" style="margin-top:6px;">
      <span class="color-primary" style="flex-shrink:0;">${ICONS.lock}</span>
      <span>Tu PAT <strong>NO se almacena en ningún sitio</strong> (ni en el navegador, ni en almacenamiento local ni en servidores): solo se usa en memoria en este instante para crear la rama y abrir la PR automáticamente. Permisos: <em>Contents</em> y <em>Pull requests</em> (Read &amp; write).</span>
    </div>
  `;
}

function renderInlinePrSection({
  sendPr,
  autoBranchName,
  tokenValue,
  isSubmitting,
  localOnlyNotice,
}) {
  return `
    <div style="display:flex;flex-direction:column;gap:8px;">
      <label class="checkbox-row" style="border:1px solid var(--outline-variant);border-radius:10px;padding:10px;background:${sendPr ? 'color-mix(in srgb, var(--primary-container) 45%, transparent)' : 'color-mix(in srgb, var(--surface-variant) 45%, transparent)'};">
        <input id="inline-send-pr-checkbox" type="checkbox" class="checkbox-control" ${sendPr ? 'checked' : ''} ${isSubmitting ? 'disabled' : ''} data-action="toggle-inline-send-pr" />
        <div style="flex:1;">
          <div style="font-size:14px;font-weight:600;">Enviar también como Pull Request</div>
          <div style="font-size:12px;color:var(--on-surface-variant);">
            Se creará una rama automática hacia <code>main</code> pendiente de validación para compartirlo.
          </div>
        </div>
      </label>
      ${!sendPr
        ? `
          <div class="notice-box tertiary">
            <span style="flex-shrink:0;">${ICONS.info}</span>
            <span>${escapeHtml(localOnlyNotice)}</span>
          </div>
        `
        : `
          ${renderAutoBranchPreviewHtml(autoBranchName)}
          <div>
            <label for="pr-token-input" style="display:block;font-size:12px;color:var(--on-surface-variant);margin-bottom:4px;">Token personal GitHub (PAT) *</label>
            <input id="pr-token-input" type="password" autocomplete="off" class="text-input" placeholder="github_pat_… o ghp_…" value="${escapeHtml(tokenValue || '')}" ${isSubmitting ? 'disabled' : ''} />
            ${renderPatPrivacyNoticeHtml()}
          </div>
        `}
    </div>
  `;
}

function renderPrFeedbackBox(p) {
  return `
    ${p.submitting
      ? `
        <div class="notice-box surface" style="align-items:center;">
          <span class="spinner" style="width:18px;height:18px;border-width:2px;flex-shrink:0;"></span>
          <span>${escapeHtml(p.statusText || 'Creando rama y abriendo Pull Request hacia main…')}</span>
        </div>
      `
      : ''}
    ${p.error
      ? `<div class="notice-box" style="background:var(--error-container);color:var(--on-error-container);">${escapeHtml(p.error)}</div>`
      : ''}
    ${p.result
      ? `
        <div class="notice-box secondary" style="flex-direction:column;gap:8px;">
          <strong style="font-size:14px;">PR #${p.result.pullRequestNumber} lista en rama '${escapeHtml(p.result.branchName)}'</strong>
          <span>${p.result.usedFork
            ? 'Se creó un fork automático y la Pull Request quedó abierta hacia main pendiente de validación.'
            : 'Pull Request abierta hacia main pendiente de validación.'}</span>
          <a class="btn btn-primary btn-full" href="${escapeHtml(p.result.pullRequestUrl)}" target="_blank" rel="noopener noreferrer" style="text-decoration:none;">
            Abrir PR #${p.result.pullRequestNumber} en GitHub
          </a>
        </div>
      `
      : ''}
  `;
}

// --- Screen Renderers ---

function renderExamsHubScreen() {
  const exams = getAllExams();
  const syncConnected = Boolean(state.currentUser);

  const topBar = `
    <header class="top-bar">
      <div class="top-bar-inner">
        <div class="top-bar-left">
          <img src="./favicon.png" alt="Exam Prep" class="brand-icon" />
          <div class="top-titles">
            <h1 class="top-title">Exam Prep</h1>
            <p class="top-subtitle">Exámenes disponibles</p>
          </div>
        </div>
        <div class="top-actions">
          <button type="button" class="icon-btn" title="Cambiar tema claro/oscuro" aria-label="Cambiar tema" data-action="toggle-theme">
            ${ICONS.sunMoon}
          </button>
          <button type="button" class="icon-btn ${syncConnected ? 'sync-connected' : ''}" title="Sincronización Google" aria-label="Sincronización Google" data-action="open-sync">
            ${syncConnected ? ICONS.cloudDone : ICONS.cloudOff}
          </button>
        </div>
      </div>
    </header>
  `;

  const cardsHtml = exams
    .map((entry) => {
      const isDefault = entry.id === state.selectedExamId;
      const stats = getExamHubStats(entry.id);
      const ov = getExamOverrides(entry.id);
      const hasQuestionOverride = !entry.isCustom && (ov.en || ov.es);
      const hasOverride = entry.isCustom ? ov.comments : (ov.en || ov.es || ov.comments);
      const hasComments = Boolean(entry.commentsPath || entry.hasCommentsFile || ov.comments);
      const hasEs = Boolean(entry.questionsEsPath || entry.secondaryLanguage || ov.es);

      return `
        <article class="exam-hub-card ${isDefault ? 'selected' : ''}">
          <div class="exam-hub-card-head">
            <div style="flex:1;min-width:0;">
              <div class="badge-row" style="margin-bottom:6px;">
                <span class="pill-solid-primary mono-badge">${escapeHtml(entry.shortCode || entry.id.toUpperCase())}</span>
                <span class="tag-chip tag-neutral">${escapeHtml(entry.provider)}</span>
                ${isDefault ? `<span class="tag-chip tag-secondary">${ICONS.check}<span>Predeterminado</span></span>` : ''}
              </div>
              <h2 class="exam-title">${escapeHtml(entry.title)}</h2>
              ${entry.description ? `<p class="exam-desc">${escapeHtml(entry.description)}</p>` : ''}
            </div>
            ${entry.isCustom
              ? `<button type="button" class="icon-btn color-error" title="Eliminar examen" aria-label="Eliminar examen" data-action="ask-delete-exam" data-exam-id="${escapeHtml(entry.id)}">${ICONS.trash}</button>`
              : ''}
          </div>

          <div class="badge-row">
            <span class="tag-chip ${hasQuestionOverride ? 'tag-secondary' : 'tag-neutral'}">${hasEs ? 'Idiomas: EN / ES' : `Idioma: ${escapeHtml(entry.primaryLanguage || 'EN')}`}${hasQuestionOverride ? ' · Local' : ''}</span>
            <span class="tag-chip ${ov.comments ? 'tag-secondary' : 'tag-neutral'}">
              ${ov.comments && entry.commentsPath && !entry.isCustom
                ? 'Comentarios: incluidos + locales'
                : ov.comments
                  ? 'Comentarios locales'
                  : hasComments
                    ? 'Comentarios incluidos'
                    : 'Sin comentarios'}
            </span>
            ${stats.attempted > 0 || stats.failed > 0
              ? `<span class="tag-chip tag-neutral mono-badge">${stats.mastered} OK · ${stats.failed} KO</span>`
              : ''}
            ${stats.activeSession
              ? `<span class="tag-chip tag-tertiary">En curso (${stats.activeSession.currentIndex + 1}/${stats.activeSession.questionNumbers.length})</span>`
              : ''}
          </div>

          <div style="display:flex;flex-direction:column;gap:8px;">
            <button type="button" class="btn btn-primary btn-full" data-action="select-exam" data-exam-id="${escapeHtml(entry.id)}">
              <span>${isDefault ? 'Continuar examen' : 'Abrir examen'}</span>
              ${ICONS.arrowForward}
            </button>
            <button type="button" class="btn btn-outlined btn-full" data-action="request-import-comments" data-exam-id="${escapeHtml(entry.id)}">
              ${ICONS.upload}
              <span>Actualizar preguntas y/o comentarios</span>
            </button>
            ${hasOverride
              ? `<button type="button" class="btn btn-text" style="align-self:flex-end;" data-action="clear-local-comments" data-exam-id="${escapeHtml(entry.id)}">${hasQuestionOverride ? 'Quitar cambios locales' : 'Quitar comentarios locales'}</button>`
              : ''}
            ${entry.isCustom || hasOverride
              ? `
                <button type="button" class="btn btn-outlined btn-full" data-action="open-share-pr" data-exam-id="${escapeHtml(entry.id)}">
                  ${ICONS.upload}
                  <span>Enviar PR a GitHub</span>
                </button>
              `
              : ''}
          </div>
        </article>
      `;
    })
    .join('');

  return {
    ambient: true,
    html: `
      ${topBar}
      <main class="main-content">
        <div class="notice-box primary" style="align-items:center;">
          <span class="color-primary" style="flex-shrink:0;">${ICONS.school}</span>
          <div>
            <strong style="display:block;font-size:14px;">Elige tu certificación o importa un banco nuevo</strong>
            <span>El último examen abierto queda como predeterminado al volver a entrar, pero siempre puedes regresar aquí para cambiar de examen.</span>
          </div>
        </div>

        <div style="display:flex;flex-direction:column;gap:14px;">
          ${cardsHtml}
        </div>

        <button type="button" class="btn btn-primary btn-lg btn-full" data-action="open-import-exam">
          ${ICONS.plus}
          <span>Añadir examen (JSON)</span>
        </button>
      </main>
    `,
  };
}

function renderHomeScreen() {
  const activeExam = getActiveExamEntry();
  const examId = activeExam?.id || state.selectedExamId || DEFAULT_EXAM_ID;
  const metrics = getComputedMetrics(examId);
  const active = getLatestActiveSession(examId);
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
  const hasSpanish = bank?.hasSpanishTranslation !== false;
  const topTitle = activeExam?.title || 'Exam Prep';
  const topSubtitle = activeExam
    ? `${activeExam.shortCode} · ${activeExam.provider}`
    : 'Simulador de certificaciones';

  const topBar = `
    <header class="top-bar">
      <div class="top-bar-inner">
        <div class="top-bar-left">
          <button type="button" class="icon-btn" title="Inicio / Cambiar examen" aria-label="Inicio y lista de exámenes" data-action="go-exams">
            ${ICONS.apps}
          </button>
          <div class="top-titles">
            <h1 class="top-title">${escapeHtml(topTitle)}</h1>
            <p class="top-subtitle">${escapeHtml(topSubtitle)}</p>
          </div>
        </div>
        <div class="top-actions">
          <button type="button" class="icon-btn" title="Cambiar tema claro/oscuro" aria-label="Cambiar tema" data-action="toggle-theme">
            ${ICONS.sunMoon}
          </button>
          ${hasSpanish
            ? `
              <button type="button" class="icon-btn" title="Registro de traducciones" aria-label="Registro de traducciones" data-action="open-translations">
                ${ICONS.translate}
                ${metrics.openReportsCount > 0 ? `<span class="icon-badge">${metrics.openReportsCount}</span>` : ''}
              </button>
            `
            : ''}
          <button type="button" class="icon-btn ${syncConnected ? 'sync-connected' : ''}" title="Sincronización Google" aria-label="Sincronización Google" data-action="open-sync">
            ${syncConnected ? ICONS.cloudDone : ICONS.cloudOff}
          </button>
        </div>
      </div>
    </header>
  `;

  const commentsLoadedCount = state.commentsByQuestion.size;
  const activeOv = getExamOverrides(examId);
  const hasQuestionOverrideHome = !activeExam?.isCustom && (activeOv.en || activeOv.es);
  const hasAnyOverrideHome = state.hasImportedCommentsOverride || hasQuestionOverrideHome;
  const commentsSourceLabel = state.hasImportedCommentsOverride ? 'incluidos + locales' : 'archivo incluido';
  const commentsCardHtml = `
    <section class="card card-md" style="background:color-mix(in srgb, var(--surface-variant) 42%, var(--surface));">
      <div style="display:flex;align-items:flex-start;gap:10px;">
        <span class="color-primary" style="flex-shrink:0;margin-top:2px;">${ICONS.forum}</span>
        <div style="flex:1;">
          <div style="font-size:14px;font-weight:600;">Preguntas y comentarios (JSON)</div>
          <div style="font-size:12.5px;color:var(--on-surface-variant);">
            ${commentsLoadedCount > 0
              ? `${commentsLoadedCount} pregunta(s) con comentarios (${commentsSourceLabel}).${hasQuestionOverrideHome ? ' Preguntas locales activas.' : ''} Se muestran bajo demanda tras responder.`
              : `Sin comentarios cargados todavía para este examen.${hasQuestionOverrideHome ? ' Preguntas locales activas.' : ''}`}
          </div>
        </div>
      </div>
      <div style="display:flex;flex-direction:column;gap:8px;">
        <div style="display:flex;gap:8px;flex-wrap:wrap;">
          <button type="button" class="btn btn-outlined" style="flex:1;" data-action="request-import-comments" data-exam-id="${escapeHtml(examId)}">
            ${ICONS.upload}
            <span>Actualizar preguntas y/o comentarios</span>
          </button>
          <button type="button" class="btn btn-outlined" data-action="go-exams">
            ${ICONS.apps}
            <span>Exámenes</span>
          </button>
        </div>
        ${hasAnyOverrideHome
          ? `<button type="button" class="btn btn-text" style="align-self:flex-end;" data-action="clear-local-comments" data-exam-id="${escapeHtml(examId)}">${hasQuestionOverrideHome ? 'Quitar cambios locales' : 'Quitar comentarios locales'}</button>`
          : ''}
      </div>
    </section>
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
              ${bank.tiedCount} con empate comunitario y ${bank.noVotesCount} sin votos. Toca para ver el detalle.
            </div>
          </div>
        </button>
      `
      : '';

  const isAceExam = String(examId).toLowerCase() === 'ace';
  const aceOrderNoticeHtml = isAceExam
    ? `
      <div class="notice-box tertiary">
        <span style="flex-shrink:0;">${ICONS.info}</span>
        <span><strong>Nota sobre ACE:</strong> este examen aún no se ha actualizado con el orden correcto de las preguntas.</span>
      </div>
    `
    : '';

  return {
    ambient: true,
    html: `
      ${topBar}
      <main class="main-content">
        ${resumeHtml}
        ${aceOrderNoticeHtml}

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

        <button type="button" class="btn btn-primary btn-lg btn-full" data-action="open-config" data-pool="" data-random="">
          ${ICONS.tune}
          <span>Configurar nuevo test</span>
        </button>

        ${commentsCardHtml}

        ${excludedNoticeHtml}
      </main>
    `,
  };
}

function renderConfigScreen() {
  const examId = state.selectedExamId || DEFAULT_EXAM_ID;
  const isAceExam = String(examId).toLowerCase() === 'ace';
  const metrics = getComputedMetrics(examId);
  const cfg = state.config;
  const onlyUnansweredChecked = cfg.selectedPool === PoolType.UNANSWERED_ONLY;
  const { availableTopics, canFilterTopics, activeSelected, topicCounts, candidatePool } =
    getConfigTopicContext(examId);
  const availablePoolCount = candidatePool.length;

  const parsedCustom = Math.max(1, parseInt(cfg.customCountText, 10) || 1);
  const requestedCount = cfg.useCustomCount ? parsedCustom : cfg.presetCount;
  const effectiveCount =
    cfg.selectedStrategy === SelectionType.RANDOM
      ? Math.min(requestedCount, Math.max(0, availablePoolCount))
      : availablePoolCount;
  const recentWindowSize =
    effectiveCount > 0 ? Math.min(effectiveCount * 2, availablePoolCount) : 0;

  const excludedCount = state.bank?.excludedQuestions.length || 0;
  const hasSpanish = state.bank?.hasSpanishTranslation !== false;
  const infoText = `${hasSpanish ? 'Idioma principal: inglés (puedes cambiar a castellano en cualquier pregunta sin salir del test).' : 'Idioma del banco: inglés.'}${excludedCount > 0 ? ` ${excludedCount} preguntas empatadas o sin votos excluidas.` : ''}`;

  const topicFilterHtml = canFilterTopics
    ? `
        <section class="card">
          <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap;">
            <h2 class="section-title" style="margin:0;">Topics</h2>
            <span style="font-size:12px;color:var(--on-surface-variant);">
              ${activeSelected.length === 0 ? 'Todos seleccionados' : `${activeSelected.length} topic(s) activo(s)`}
            </span>
          </div>
          <p style="margin:0;font-size:12.5px;color:var(--on-surface-variant);">
            Elige uno o varios topics para filtrar las preguntas. Puedes combinarlo con las preguntas más recientes.
          </p>
          <div class="chip-row">
            <button type="button" class="filter-chip ${activeSelected.length === 0 ? 'selected' : ''}" data-action="cfg-topic-all">
              Todos (${availableTopics.reduce((acc, t) => acc + (topicCounts[t] || 0), 0)})
            </button>
            ${availableTopics
              .map((topic) => {
                const isSel = activeSelected.includes(topic);
                const count = topicCounts[topic] || 0;
                return `
                  <button type="button" class="filter-chip ${isSel ? 'selected' : ''}" data-action="cfg-topic-toggle" data-topic="${escapeHtml(topic)}">
                    Topic ${escapeHtml(topic)} (${count})
                  </button>
                `;
              })
              .join('')}
          </div>
          ${availablePoolCount === 0 && activeSelected.length > 0
            ? `<p style="margin:0;font-size:12px;color:var(--error);">No hay preguntas que coincidan con los topics y el origen seleccionados.</p>`
            : ''}
        </section>
      `
    : '';

  const randomHelperSubtitle = cfg.recentFirst
    ? cfg.randomizeSelection
      ? effectiveCount > 0
        ? `Mezcla las ${recentWindowSize} más recientes (ventana 2×) y saca ${effectiveCount} al azar.`
        : 'Mezcla el doble de las preguntas pedidas más recientes (ventana 2×).'
      : effectiveCount > 0
        ? `Saca exactamente las ${effectiveCount} más recientes en orden de mayor a menor nº.`
        : 'Saca exactamente las X preguntas más recientes en orden descendente.'
    : cfg.randomizeSelection
      ? effectiveCount > 0
        ? `Selecciona ${effectiveCount} preguntas al azar.`
        : 'Selecciona las preguntas al azar.'
      : effectiveCount > 0
        ? `Saca las primeras ${effectiveCount} en orden numérico ascendente.`
        : 'Saca las primeras X en orden numérico ascendente.';

  const shuffleAllSubtitle = cfg.shuffleAllQuestions
    ? 'Baraja todas las preguntas seleccionadas.'
    : cfg.recentFirst
      ? 'Desactivado ordena de más reciente a más antigua (mayor a menor nº).'
      : 'Desactivado mantiene el orden numérico del examen.';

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

        ${topicFilterHtml}

        <section class="card">
          <h2 class="section-title">2. Selección y cantidad</h2>

          <label class="switch-row">
            <div style="flex:1;">
              <div style="font-size:14px;font-weight:500;">Priorizar preguntas más recientes</div>
              <div style="font-size:12px;color:var(--on-surface-variant);">
                Ordena de forma inversa: a menor nº de pregunta, más antigua es.
              </div>
            </div>
            <input type="checkbox" class="switch-input" ${cfg.recentFirst ? 'checked' : ''} data-action="cfg-recent-first" />
          </label>

          ${isAceExam
            ? `
              <div class="notice-box tertiary">
                <span style="flex-shrink:0;">${ICONS.info}</span>
                <span>Nota: el examen de ACE aún no se ha actualizado dejando el orden correcto de las preguntas.</span>
              </div>
            `
            : ''}

          <hr class="divider" />

          <div class="chip-row">
            <button type="button" class="filter-chip ${cfg.selectedStrategy === SelectionType.RANDOM ? 'selected' : ''}" data-action="cfg-strategy" data-strategy="RANDOM">
              Por cantidad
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
              <label class="switch-row">
                <div style="flex:1;">
                  <div style="font-size:14px;font-weight:500;">Orden aleatorio${cfg.recentFirst ? ' (ventana 2×)' : ''}</div>
                  <div id="cfg-random-helper" style="font-size:12px;color:var(--on-surface-variant);">${escapeHtml(randomHelperSubtitle)}</div>
                </div>
                <input type="checkbox" class="switch-input" ${cfg.randomizeSelection ? 'checked' : ''} data-action="cfg-randomize-selection" />
              </label>
              ${availablePoolCount > 0 && availablePoolCount < requestedCount
                ? `<p style="margin:0;font-size:12px;color:var(--tertiary);">Solo hay ${availablePoolCount} preguntas en este origen; se incluirán todas ellas.</p>`
                : ''}
            `
            : `
              <label class="switch-row">
                <div style="flex:1;">
                  <div style="font-size:14px;font-weight:500;">Barajar orden completo</div>
                  <div style="font-size:12px;color:var(--on-surface-variant);">${escapeHtml(shuffleAllSubtitle)}</div>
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

        ${excludedCount > 0 || hasSpanish
          ? `
            <div style="display:flex;align-items:flex-start;gap:8px;font-size:12.5px;color:var(--on-surface-variant);">
              <span style="flex-shrink:0;">${ICONS.info}</span>
              <span>${escapeHtml(infoText)}</span>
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

  const examId = session.examId || state.selectedExamId || DEFAULT_EXAM_ID;
  const hasSpanish = state.bank.hasSpanishTranslation !== false;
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
  const deferredCount = getSessionDeferredCount(session, questions);
  const selectedNorm = session.answersByQuestion[String(question.number)] || '';
  const selectedSet = selectionToSet(selectedNorm);
  const isPracticeRevealed =
    session.mode === TestMode.PRACTICE && (session.revealedNumbers || []).includes(question.number);
  const isCurrentDeferred = !isPracticeRevealed && (session.deferredNumbers || []).includes(question.number);
  const isLast = safeIdx === total - 1;
  const progressRec = getExamProgressRecord(examId, question.number);
  const currentOverride = progressRec?.manualOverride || ManualOverride.NONE;
  const canCheckPractice = selectedSet.size >= question.requiredSelectionCount;
  const isPremarkedMode =
    (session.mode === TestMode.PRACTICE && !isPracticeRevealed) ||
    isCurrentDeferred ||
    (selectedSet.size > 0 && selectedSet.size < question.requiredSelectionCount);
  const lang = hasSpanish ? (session.displayLanguage || DisplayLanguage.EN) : DisplayLanguage.EN;
  const progressPct = Math.round(((safeIdx + 1) / total) * 100);

  const deferredBadgeHtml = isCurrentDeferred
    ? `<span class="tag-chip tag-deferred">${ICONS.clock.replace('width="18" height="18"', 'width="14" height="14"')}<span>Más tarde</span></span>`
    : '';

  const deferredConfirmBannerHtml =
    isCurrentDeferred && session.mode === TestMode.EXAM && canCheckPractice
      ? `
        <div class="deferred-banner">
          <span>Tienes una respuesta premarcada para más tarde.</span>
          <button type="button" class="btn btn-text" style="min-height:48px;" data-action="unmark-deferred" data-q="${question.number}">Confirmar</button>
        </div>
      `
      : '';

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
      const isPremarkedSelected = isSelected && !isPracticeRevealed && isPremarkedMode;
      let cls = 'choice-card';
      if (isPracticeRevealed && isWinner) cls += ' revealed-winner';
      else if (isPracticeRevealed && isSelected && !isWinner) cls += ' revealed-wrong';
      else if (isPremarkedSelected) cls += ' premarked';
      else if (isSelected) cls += ' selected';

      const text = lang === DisplayLanguage.EN ? ch.textEn : ch.textEs;
      const trailingHtml =
        isPracticeRevealed && isWinner
          ? `<span class="color-secondary" style="flex-shrink:0;">${ICONS.check}</span>`
          : isPremarkedSelected
            ? `<span style="flex-shrink:0;color:var(--deferred-on-container);" title="Respuesta premarcada">${ICONS.clock}</span>`
            : '';
      return `
        <button type="button" class="${cls}" data-action="toggle-choice" data-key="${escapeHtml(ch.key)}">
          <span class="choice-letter">${escapeHtml(ch.key)}</span>
          <span class="choice-text">${escapeHtml(text)}</span>
          ${trailingHtml}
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
        ${renderCommunityCommentsSection(question.number, 'practice')}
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

  const deferTopRowHtml = !isPracticeRevealed
    ? `
      <div class="bottom-bar-row">
        <button type="button" class="btn btn-deferred ${isCurrentDeferred ? 'active' : ''}" style="flex:1;" data-action="defer-question">
          ${ICONS.clock}
          <span>${isCurrentDeferred && isLast ? 'Guardada para más tarde' : 'Responder más tarde'}</span>
        </button>
        ${session.mode === TestMode.EXAM && !isLast
          ? `<button type="button" class="btn btn-outlined" data-action="open-finish-dialog">Terminar</button>`
          : ''}
      </div>
    `
    : '';

  let primaryBottomActionHtml = '';
  if (session.mode === TestMode.PRACTICE && !isPracticeRevealed) {
    primaryBottomActionHtml = `
      <button type="button" class="btn btn-primary" style="flex:1;" ${!canCheckPractice ? 'disabled' : ''} data-action="check-practice">
        Comprobar
      </button>
      ${!isLast
        ? `<button type="button" class="btn btn-outlined" data-action="next-question">
             <span>Siguiente</span>
             ${ICONS.arrowForward}
           </button>`
        : `<button type="button" class="btn btn-secondary" data-action="finish-test">
             <span>Finalizar</span>
           </button>`}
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
      <button type="button" class="btn btn-secondary" style="flex:1;" data-action="${(remaining > 0 || deferredCount > 0) && session.mode === TestMode.EXAM ? 'open-finish-dialog' : 'finish-test'}">
        ${ICONS.checkCircle}
        <span>Finalizar examen</span>
      </button>
    `;
  }

  const promptText = lang === DisplayLanguage.EN ? question.textEn : question.textEs;
  const subtitleText = `Pregunta #${question.number} · ${TEST_MODE_META[session.mode]?.labelEs || session.mode}${deferredCount > 0 ? ` · ${deferredCount} más tarde` : ''}`;

  return {
    ambient: false,
    html: `
      <header class="top-bar">
        <div class="top-bar-inner">
          <div class="top-bar-left">
            <button type="button" class="icon-btn" title="Pausar y volver al inicio" aria-label="Pausar y volver al inicio" data-action="go-home">${ICONS.close}</button>
            <div class="top-titles">
              <div class="mono-stat">${safeIdx + 1} / ${total}</div>
              <div class="top-subtitle">${escapeHtml(subtitleText)}</div>
            </div>
          </div>
          <div class="top-actions">
            ${renderLanguageToggle(lang, hasSpanish)}
            ${hasSpanish
              ? `<button type="button" class="icon-btn" title="Reportar traducción" aria-label="Reportar traducción" data-action="open-report" data-q="${question.number}">${ICONS.flag}</button>`
              : ''}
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
            ${deferredBadgeHtml}
            ${overrideBadgeHtml}
          </div>
          ${deferredConfirmBannerHtml}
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
          ${deferTopRowHtml}
          <div class="bottom-bar-row">
            <button type="button" class="btn btn-outlined" ${safeIdx <= 0 ? 'disabled' : ''} aria-label="Anterior" data-action="prev-question">
              ${ICONS.arrowBack}
            </button>
            ${primaryBottomActionHtml}
          </div>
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

  const examId = session.examId || state.selectedExamId || DEFAULT_EXAM_ID;
  const hasSpanish = state.bank.hasSpanishTranslation !== false;
  const questions = session.questionNumbers.map((n) => state.bank.questionsByNumber.get(n)).filter(Boolean);
  const items = questions.map((q) => {
    const selected = session.answersByQuestion[String(q.number)] || '';
    const autoCorrect = isSelectionCorrect(q, selected);
    const override = getExamProgressRecord(examId, q.number)?.manualOverride || ManualOverride.NONE;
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
  const lang = hasSpanish ? (session.displayLanguage || DisplayLanguage.EN) : DisplayLanguage.EN;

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
            ${renderCommunityCommentsSection(q.number, 'summary')}
            ${hasSpanish
              ? `
                <button type="button" class="btn btn-outlined btn-full" data-action="open-report" data-q="${q.number}">
                  ${ICONS.flag}
                  <span>Reportar error de traducción</span>
                </button>
              `
              : ''}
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
            ${renderLanguageToggle(lang, hasSpanish)}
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
  const activeExamId = state.selectedExamId;
  const allReports = Object.values(state.reportsById)
    .filter((r) => !activeExamId || (r.examId || DEFAULT_EXAM_ID) === activeExamId)
    .sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0));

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
            const examBadge = (rep.examId || DEFAULT_EXAM_ID).toUpperCase();
            return `
              <article class="card card-md">
                <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap;">
                  <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;">
                    <span class="mono-stat">Pregunta #${rep.questionNumber}</span>
                    <span class="tag-chip tag-neutral mono-badge">${escapeHtml(examBadge)}</span>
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
    const examId = session?.examId || state.selectedExamId || DEFAULT_EXAM_ID;
    const questions = (session?.questionNumbers || [])
      .map((n) => state.bank?.questionsByNumber.get(n))
      .filter(Boolean);
    const total = questions.length;
    const statuses = questions.map((q) => getQuestionMapStatus(session, q, examId));
    const correctCount = statuses.filter((s) => s === 'correct').length;
    const wrongCount = statuses.filter((s) => s === 'wrong').length;
    const deferredCount = statuses.filter((s) => s === 'deferred').length;
    const unseenCount = statuses.filter((s) => s === 'unseen').length;

    contentHtml = `
      <div style="display:flex;align-items:center;justify-content:space-between;">
        <h2 class="top-title">Mapa de preguntas (${correctCount + wrongCount}/${total} corregidas)</h2>
        <button type="button" class="icon-btn" aria-label="Cerrar" data-action="close-modal">${ICONS.close}</button>
      </div>
      <div class="map-legend">
        <span class="map-legend-item"><span class="map-legend-dot correct"></span>Correcta (${correctCount})</span>
        <span class="map-legend-item"><span class="map-legend-dot wrong"></span>Errónea (${wrongCount})</span>
        <span class="map-legend-item"><span class="map-legend-dot deferred"></span>Más tarde (${deferredCount})</span>
        <span class="map-legend-item"><span class="map-legend-dot unseen"></span>Sin ver (${unseenCount})</span>
      </div>
      <div class="question-grid">
        ${questions
          .map((_, idx) => {
            const isCurr = idx === session.currentIndex;
            const status = statuses[idx];
            const cls = `grid-cell ${status}${isCurr ? ' current' : ''}`;
            return `<button type="button" class="${cls}" data-action="grid-jump" data-idx="${idx}">${idx + 1}</button>`;
          })
          .join('')}
      </div>
    `;
  } else if (state.modal === 'finish') {
    const session = state.sessionsById[state.activeSessionId];
    const questions = (session?.questionNumbers || [])
      .map((n) => state.bank?.questionsByNumber.get(n))
      .filter(Boolean);
    const total = session?.questionNumbers.length || 0;
    const answered = Object.keys(session?.answersByQuestion || {}).length;
    const unanswered = total - answered;
    const deferredTotal = getSessionDeferredCount(session, questions);
    const finishMessage =
      deferredTotal > 0 && unanswered > 0
        ? `Tienes ${deferredTotal} pregunta(s) para responder más tarde y ${unanswered} sin responder de ${total}. Al finalizar verás la corrección completa y los votos de la comunidad.`
        : deferredTotal > 0
          ? `Tienes ${deferredTotal} pregunta(s) marcadas para responder más tarde de ${total}. Al finalizar verás la corrección completa y los votos de la comunidad.`
          : unanswered > 0
            ? `Tienes ${unanswered} pregunta(s) sin responder de ${total}. Al finalizar verás la corrección completa y los votos de la comunidad.`
            : `Has respondido las ${total} preguntas. ¿Quieres pasar al resumen y corrección?`;
    contentHtml = `
      <h2 class="top-title">¿Finalizar examen ahora?</h2>
      <p style="margin:0;font-size:14px;color:var(--on-surface-variant);">
        ${escapeHtml(finishMessage)}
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
  } else if (state.modal === 'import_exam') {
    const p = state.modalPayload || {};
    const isSubmitting = Boolean(p.submitting);
    const isSuccess = Boolean(p.result);
    const autoBranch = buildExamBranchName(p.title || p.shortCode || 'nuevo-examen', { commentsOnly: false });

    contentHtml = `
      <div style="display:flex;align-items:center;justify-content:space-between;">
        <h2 class="top-title">Añadir examen (JSON)</h2>
        <button type="button" class="icon-btn" aria-label="Cerrar" ${isSubmitting ? 'disabled' : ''} data-action="close-modal">${ICONS.close}</button>
      </div>
      <p style="margin:0;font-size:13px;color:var(--on-surface-variant);">
        Sube el JSON principal de preguntas y, opcionalmente, la traducción al castellano y su archivo <code>comments.json</code>.
      </p>
      <div style="display:flex;flex-direction:column;gap:10px;">
        <input id="import-exam-title" type="text" maxlength="80" class="text-input" placeholder="Nombre del examen * (Ej. Professional Cloud Architect)" value="${escapeHtml(p.title || '')}" ${isSubmitting || isSuccess ? 'disabled' : ''} />
        <div style="display:flex;gap:8px;">
          <input id="import-exam-code" type="text" maxlength="8" class="text-input" style="flex:1;" placeholder="Siglas (PCA)" value="${escapeHtml(p.shortCode || '')}" ${isSubmitting || isSuccess ? 'disabled' : ''} />
          <input id="import-exam-provider" type="text" maxlength="40" class="text-input" style="flex:1.4;" placeholder="Proveedor" value="${escapeHtml(p.provider || 'Google Cloud')}" ${isSubmitting || isSuccess ? 'disabled' : ''} />
        </div>
        <input id="import-exam-desc" type="text" maxlength="160" class="text-input" placeholder="Descripción (opcional)" value="${escapeHtml(p.description || '')}" ${isSubmitting || isSuccess ? 'disabled' : ''} />

        <label for="pick-custom-questions" class="file-picker-btn ${p.questionsText ? 'loaded' : ''}">
          <span>${p.questionsName ? `1. ${escapeHtml(p.questionsName)} ✓` : '1. Seleccionar questions.json *'}</span>
          ${ICONS.upload}
        </label>
        <input id="pick-custom-questions" type="file" accept=".json,application/json" class="sr-only-file" data-file-action="import-draft-file" data-field="questions" ${isSubmitting || isSuccess ? 'disabled' : ''} />

        <label for="pick-custom-es" class="file-picker-btn ${p.questionsEsText ? 'loaded' : ''}">
          <span>${p.questionsEsName ? `2. ${escapeHtml(p.questionsEsName)} ✓` : '2. Traducción ES (opcional)'}</span>
          ${ICONS.upload}
        </label>
        <input id="pick-custom-es" type="file" accept=".json,application/json" class="sr-only-file" data-file-action="import-draft-file" data-field="questionsEs" ${isSubmitting || isSuccess ? 'disabled' : ''} />

        <label for="pick-custom-comments" class="file-picker-btn ${p.commentsText ? 'loaded' : ''}">
          <span>${p.commentsName ? `3. ${escapeHtml(p.commentsName)} ✓` : '3. Archivo comments.json (opcional)'}</span>
          ${ICONS.forum}
        </label>
        <input id="pick-custom-comments" type="file" accept=".json,.txt,application/json,text/plain" class="sr-only-file" data-file-action="import-draft-file" data-field="comments" ${isSubmitting || isSuccess ? 'disabled' : ''} />

        ${renderInlinePrSection({
          sendPr: Boolean(p.sendPr),
          autoBranchName: autoBranch,
          tokenValue: p.githubToken || '',
          isSubmitting: isSubmitting || isSuccess,
          localOnlyNotice: 'Solo local: si no envías la PR, este examen y sus archivos solo se verán en local en este navegador.',
        })}
      </div>

      ${renderPrFeedbackBox(p)}

      <div style="display:flex;justify-content:flex-end;gap:10px;margin-top:4px;">
        ${isSuccess
          ? `<button type="button" class="btn btn-primary" data-action="finish-import-exam-pr">Listo</button>`
          : `
            <button type="button" class="btn btn-text" ${isSubmitting ? 'disabled' : ''} data-action="close-modal">Cancelar</button>
            <button type="button" class="btn btn-primary" ${isSubmitting ? 'disabled' : ''} data-action="submit-import-exam">${p.sendPr ? 'Importar y enviar PR' : 'Importar solo en local'}</button>
          `}
      </div>
    `;
  } else if (state.modal === 'import_comments') {
    const p = state.modalPayload || {};
    const isSubmitting = Boolean(p.submitting);
    const isSuccess = Boolean(p.result);
    const includeEn = Boolean(p.questionsEnText);
    const includeEs = Boolean(p.questionsEsText);
    const includeComments = Boolean(p.commentsText);
    const hasAnyFile = includeEn || includeEs || includeComments;
    const autoBranch = hasAnyFile
      ? buildExamBranchName(p.examTitle || p.examId || 'examen', {
          includeQuestionsEn: includeEn,
          includeQuestionsEs: includeEs,
          includeComments: includeComments,
        })
      : '';

    const renderOptionalPickerRow = ({ inputId, field, loadedName, defaultLabel, iconHtml }) => `
      <div style="display:flex;align-items:center;gap:6px;">
        <label for="${inputId}" class="file-picker-btn ${loadedName ? 'loaded' : ''}" style="flex:1;margin:0;">
          <span>${loadedName ? `${escapeHtml(loadedName)} ✓` : defaultLabel}</span>
          ${iconHtml}
        </label>
        ${loadedName && !isSubmitting && !isSuccess
          ? `<button type="button" class="icon-btn" title="Quitar archivo" aria-label="Quitar ${defaultLabel}" data-action="clear-update-field" data-field="${field}">${ICONS.close}</button>`
          : ''}
      </div>
    `;

    contentHtml = `
      <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;">
        <h2 class="top-title">Actualizar preguntas y/o comentarios</h2>
        <button type="button" class="icon-btn" aria-label="Cerrar" ${isSubmitting ? 'disabled' : ''} data-action="close-modal">${ICONS.close}</button>
      </div>
      <p style="margin:0;font-size:13px;color:var(--on-surface-variant);">
        Sube uno, dos o los tres archivos JSON para <strong>${escapeHtml(p.examTitle || 'este examen')}</strong>. La rama de la Pull Request se ajusta automáticamente según lo que actualices.
      </p>
      <div class="notice-box tertiary">
        <span style="flex-shrink:0;">${ICONS.info}</span>
        <span>${p.alreadyHasComments
          ? 'Aviso: los archivos que subas reemplazarán la versión existente. Si desactivas la PR, solo se guardarán en local en este navegador.'
          : 'Aviso: si actualizas sin enviar PR, los cambios solo se verán en local en este navegador.'}</span>
      </div>
      <div style="display:flex;flex-direction:column;gap:10px;">
        ${renderOptionalPickerRow({
          inputId: 'pick-update-en',
          field: 'questionsEn',
          loadedName: p.questionsEnName,
          defaultLabel: '1. Preguntas en inglés (questions_en.json)',
          iconHtml: ICONS.upload,
        })}
        <input id="pick-update-en" type="file" accept=".json,application/json" class="sr-only-file" data-file-action="import-update-file" data-field="questionsEn" ${isSubmitting || isSuccess ? 'disabled' : ''} />

        ${renderOptionalPickerRow({
          inputId: 'pick-update-es',
          field: 'questionsEs',
          loadedName: p.questionsEsName,
          defaultLabel: '2. Preguntas en castellano (questions_es.json)',
          iconHtml: ICONS.translate,
        })}
        <input id="pick-update-es" type="file" accept=".json,application/json" class="sr-only-file" data-file-action="import-update-file" data-field="questionsEs" ${isSubmitting || isSuccess ? 'disabled' : ''} />

        ${renderOptionalPickerRow({
          inputId: 'pick-update-comments',
          field: 'comments',
          loadedName: p.commentsName,
          defaultLabel: '3. Comentarios (comments.json)',
          iconHtml: ICONS.forum,
        })}
        <input id="pick-update-comments" type="file" accept=".json,.txt,application/json,text/plain" class="sr-only-file" data-file-action="import-update-file" data-field="comments" ${isSubmitting || isSuccess ? 'disabled' : ''} />

        ${renderInlinePrSection({
          sendPr: Boolean(p.sendPr),
          autoBranchName: autoBranch,
          tokenValue: p.githubToken || '',
          isSubmitting: isSubmitting || isSuccess,
          localOnlyNotice: 'Solo local: si no envías la PR, los archivos que actualices solo se verán en local en este navegador.',
        })}
      </div>

      ${renderPrFeedbackBox(p)}

      <div style="display:flex;justify-content:flex-end;gap:10px;margin-top:4px;">
        ${isSuccess
          ? `<button type="button" class="btn btn-primary" data-action="close-modal">Listo</button>`
          : `
            <button type="button" class="btn btn-text" ${isSubmitting ? 'disabled' : ''} data-action="close-modal">Cancelar</button>
            <button type="button" class="btn btn-primary" ${isSubmitting || !hasAnyFile ? 'disabled' : ''} data-action="submit-import-comments">${p.sendPr ? 'Actualizar y enviar PR' : 'Actualizar solo en local'}</button>
          `}
      </div>
    `;
  } else if (state.modal === 'delete_exam') {
    const target = state.modalPayload;
    contentHtml = `
      <h2 class="top-title">¿Eliminar examen personalizado?</h2>
      <p style="margin:0;font-size:14px;color:var(--on-surface-variant);">
        Se eliminará '${escapeHtml(target?.title || '')}' y sus archivos importados de este navegador.
      </p>
      <div style="display:flex;justify-content:flex-end;gap:10px;">
        <button type="button" class="btn btn-text" data-action="close-modal">Cancelar</button>
        <button type="button" class="btn btn-error" data-action="confirm-delete-exam" data-exam-id="${escapeHtml(target?.id || '')}">Eliminar</button>
      </div>
    `;
  } else if (state.modal === 'share_exam_pr') {
    const p = state.modalPayload || {};
    const entry = p.entry || {};
    const autoBranch = getSharePrBranchName(entry);
    const isSubmitting = Boolean(p.submitting);
    contentHtml = `
      <div style="display:flex;align-items:center;justify-content:space-between;gap:10px;">
        <h2 class="top-title">Enviar PR a GitHub</h2>
        <button type="button" class="icon-btn" aria-label="Cerrar" ${isSubmitting ? 'disabled' : ''} data-action="close-modal">${ICONS.close}</button>
      </div>
      <p style="margin:0;font-size:13px;color:var(--on-surface-variant);">
        Crea automáticamente una rama para <strong>${escapeHtml(entry.title)}</strong> y abre una Pull Request hacia <code>main</code> pendiente de validación (actualiza <code>docs/</code>, Android y <code>catalog.json</code>).
      </p>
      <div style="display:flex;flex-direction:column;gap:10px;">
        ${renderAutoBranchPreviewHtml(autoBranch)}
        <div>
          <label for="pr-token-input" style="display:block;font-size:12px;color:var(--on-surface-variant);margin-bottom:4px;">Token personal GitHub (PAT) *</label>
          <input id="pr-token-input" type="password" autocomplete="off" class="text-input" placeholder="github_pat_… o ghp_…" value="${escapeHtml(p.githubToken || '')}" ${isSubmitting ? 'disabled' : ''} />
          ${renderPatPrivacyNoticeHtml()}
        </div>
      </div>

      ${renderPrFeedbackBox(p)}

      <button type="button" class="btn btn-outlined btn-full" ${isSubmitting ? 'disabled' : ''} data-action="download-pr-zip">
        ${ICONS.download}
        <span>Descargar ZIP para PR (sin token)</span>
      </button>

      <div style="display:flex;justify-content:flex-end;gap:10px;margin-top:2px;">
        <button type="button" class="btn btn-text" ${isSubmitting ? 'disabled' : ''} data-action="close-modal">Cerrar</button>
        <button type="button" class="btn btn-primary" ${isSubmitting ? 'disabled' : ''} data-action="submit-exam-pr">Crear rama y abrir PR</button>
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
        <p style="color:var(--on-surface-variant);">Cargando exámenes…</p>
      </div>
    `;
    renderModal();
    return;
  }

  if (state.loadError) {
    appEl.className = 'app-shell';
    appEl.innerHTML = `
      <div class="empty-state">
        <h1 class="top-title">No se pudo cargar el catálogo de exámenes</h1>
        <p style="color:var(--error);max-width:480px;">${escapeHtml(state.loadError)}</p>
        <button type="button" class="btn btn-primary" data-action="go-exams">Ver exámenes</button>
      </div>
    `;
    renderModal();
    return;
  }

  let view;
  if (state.route === 'exams') view = renderExamsHubScreen();
  else if (state.route === 'config') view = renderConfigScreen();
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
    if (e.target === target && !state.modalPayload?.submitting) {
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
    case 'go-exams':
      state.route = 'exams';
      state.modal = null;
      state.loadError = null;
      render({ scrollTop: true });
      break;
    case 'select-exam':
      await selectAndOpenExam(target.dataset.examId);
      break;
    case 'open-import-exam':
      state.modal = 'import_exam';
      state.modalPayload = {
        title: '',
        shortCode: '',
        provider: 'Google Cloud',
        description: '',
        questionsText: '',
        questionsName: '',
        questionsEsText: '',
        questionsEsName: '',
        commentsText: '',
        commentsName: '',
        sendPr: true,
        branchName: '',
        branchEdited: false,
        githubToken: '',
        submitting: false,
        statusText: '',
        error: '',
        result: null,
        importedExamId: null,
      };
      renderModal();
      break;
    case 'submit-import-exam':
      await handleImportCustomExamSubmit();
      break;
    case 'finish-import-exam-pr':
      state.modal = null;
      state.modalPayload = null;
      state.route = 'home';
      render({ scrollTop: true });
      break;
    case 'ask-delete-exam': {
      const ex = getAllExams().find((item) => item.id === target.dataset.examId);
      if (ex) {
        state.modal = 'delete_exam';
        state.modalPayload = ex;
        renderModal();
      }
      break;
    }
    case 'confirm-delete-exam':
      await deleteCustomExam(target.dataset.examId);
      break;
    case 'open-share-pr': {
      const ex = getAllExams().find((item) => item.id === target.dataset.examId);
      if (ex) {
        state.modal = 'share_exam_pr';
        state.modalPayload = {
          entry: ex,
          githubToken: '',
          submitting: false,
          statusText: '',
          error: '',
          result: null,
        };
        renderModal();
      }
      break;
    }
    case 'submit-exam-pr':
      await handleSubmitExamPr();
      break;
    case 'download-pr-zip':
      await handleDownloadPrZip();
      break;
    case 'request-import-comments': {
      const examId = target.dataset.examId || state.selectedExamId || DEFAULT_EXAM_ID;
      const entry = getAllExams().find((item) => item.id === examId);
      const ov = getExamOverrides(examId);
      const alreadyHasComments = Boolean(
        entry?.commentsPath ||
        entry?.hasCommentsFile ||
        ov.comments ||
        (state.selectedExamId === examId && state.commentsByQuestion.size > 0)
      );
      state.modal = 'import_comments';
      state.modalPayload = {
        examId,
        examTitle: entry?.title || examId,
        alreadyHasComments,
        questionsEnText: '',
        questionsEnName: '',
        questionsEsText: '',
        questionsEsName: '',
        commentsText: '',
        commentsName: '',
        sendPr: true,
        githubToken: '',
        submitting: false,
        statusText: '',
        error: '',
        result: null,
      };
      renderModal();
      break;
    }
    case 'clear-update-field': {
      const field = target.dataset.field;
      if (state.modal === 'import_comments' && state.modalPayload) {
        syncPrDraftFieldsFromDom();
        if (field === 'questionsEn') {
          state.modalPayload.questionsEnText = '';
          state.modalPayload.questionsEnName = '';
        } else if (field === 'questionsEs') {
          state.modalPayload.questionsEsText = '';
          state.modalPayload.questionsEsName = '';
        } else if (field === 'comments') {
          state.modalPayload.commentsText = '';
          state.modalPayload.commentsName = '';
        }
        state.modalPayload.error = '';
        renderModal();
      }
      break;
    }
    case 'submit-import-comments':
      await handleImportCommentsModalSubmit();
      break;
    case 'clear-local-comments':
      await clearLocalCommentsOverride(target.dataset.examId || state.selectedExamId || DEFAULT_EXAM_ID);
      break;
    case 'go-home':
      state.route = state.selectedExamId ? 'home' : 'exams';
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
      state.commentsUi.expanded = {};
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
    case 'cfg-topic-all':
      state.config.selectedTopics = [];
      state.config.error = null;
      render();
      break;
    case 'cfg-topic-toggle': {
      const topic = normalizeTopicId(target.dataset.topic);
      const current = new Set(state.config.selectedTopics || []);
      if (current.has(topic)) {
        current.delete(topic);
      } else {
        current.add(topic);
      }
      state.config.selectedTopics = Array.from(current);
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
      goNextQuestion();
      break;
    }
    case 'defer-question': {
      const session = state.sessionsById[state.activeSessionId];
      const qNum = session?.questionNumbers[session.currentIndex];
      if (session && qNum != null) {
        const nextIdx =
          session.currentIndex < session.questionNumbers.length - 1
            ? session.currentIndex + 1
            : null;
        deferSessionQuestion(qNum, nextIdx);
      }
      break;
    }
    case 'unmark-deferred': {
      unmarkDeferredQuestion(Number(target.dataset.q));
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
    case 'toggle-comments': {
      const ckey = target.dataset.ckey;
      state.commentsUi.expanded[ckey] = !state.commentsUi.expanded[ckey];
      render();
      break;
    }
    case 'comments-sort': {
      const ckey = target.dataset.ckey;
      state.commentsUi.sort[ckey] = target.dataset.sort;
      state.commentsUi.limit[ckey] = 15;
      render();
      break;
    }
    case 'comments-filter-choice': {
      const ckey = target.dataset.ckey;
      state.commentsUi.onlyWithChoice[ckey] = !state.commentsUi.onlyWithChoice[ckey];
      state.commentsUi.limit[ckey] = 15;
      render();
      break;
    }
    case 'comments-more': {
      const ckey = target.dataset.ckey;
      state.commentsUi.limit[ckey] = (state.commentsUi.limit[ckey] || 15) + 20;
      render();
      break;
    }
    case 'summary-filter':
      state.summaryFilter = target.dataset.filter;
      render();
      break;
    case 'toggle-summary-expand': {
      const qNum = Number(target.dataset.q);
      const session = state.sessionsById[state.activeSessionId];
      const q = state.bank?.questionsByNumber.get(qNum);
      if (!session || !q) break;
      const examId = session.examId || state.selectedExamId || DEFAULT_EXAM_ID;
      const selected = session.answersByQuestion[String(qNum)] || '';
      const autoCorrect = isSelectionCorrect(q, selected);
      const override = getExamProgressRecord(examId, qNum)?.manualOverride || ManualOverride.NONE;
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
      const activeExamId = state.selectedExamId;
      const list = Object.values(state.reportsById).filter(
        (r) => !activeExamId || (r.examId || DEFAULT_EXAM_ID) === activeExamId
      );
      const json = buildTranslationExportJson(list);
      const blob = new Blob([json], { type: 'application/json;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${activeExamId || 'exam'}_translation_reports.json`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      if (navigator.clipboard?.writeText) {
        navigator.clipboard.writeText(json).catch(() => {});
      }
      showToast('Registro exportado.');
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

document.addEventListener('change', async (e) => {
  const target = e.target;
  const fileAction = target?.dataset?.fileAction;

  if (fileAction === 'import-update-file') {
    const file = target.files?.[0];
    const field = target.dataset.field;
    if (file && state.modalPayload) {
      syncPrDraftFieldsFromDom();
      const text = await file.text();
      if (field === 'questionsEn') {
        state.modalPayload.questionsEnText = text;
        state.modalPayload.questionsEnName = file.name;
      } else if (field === 'questionsEs') {
        state.modalPayload.questionsEsText = text;
        state.modalPayload.questionsEsName = file.name;
      } else if (field === 'comments') {
        state.modalPayload.commentsText = text;
        state.modalPayload.commentsName = file.name;
      }
      state.modalPayload.error = '';
      renderModal();
    }
    return;
  }

  if (fileAction === 'import-draft-file') {
    const file = target.files?.[0];
    const field = target.dataset.field;
    if (file && state.modalPayload) {
      syncPrDraftFieldsFromDom();
      const text = await file.text();
      if (field === 'questions') {
        state.modalPayload.questionsText = text;
        state.modalPayload.questionsName = file.name;
      } else if (field === 'questionsEs') {
        state.modalPayload.questionsEsText = text;
        state.modalPayload.questionsEsName = file.name;
      } else if (field === 'comments') {
        state.modalPayload.commentsText = text;
        state.modalPayload.commentsName = file.name;
      }
      state.modalPayload.error = '';
      renderModal();
    }
    return;
  }

  const action = target?.dataset?.action;
  if (!action) return;

  if (action === 'toggle-inline-send-pr' && state.modalPayload) {
    syncPrDraftFieldsFromDom();
    state.modalPayload.sendPr = Boolean(target.checked);
    state.modalPayload.error = '';
    renderModal();
  } else if (action === 'cfg-toggle-unanswered') {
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
  } else if (action === 'cfg-recent-first') {
    state.config.recentFirst = Boolean(target.checked);
    render();
  } else if (action === 'cfg-randomize-selection') {
    state.config.randomizeSelection = Boolean(target.checked);
    render();
  }
});

document.addEventListener('input', (e) => {
  const target = e.target;
  if (target?.dataset?.action === 'cfg-custom-input') {
    const digits = String(target.value || '').replace(/\D/g, '').slice(0, 3);
    state.config.customCountText = digits;
    const examId = state.selectedExamId || DEFAULT_EXAM_ID;
    const { candidatePool } = getConfigTopicContext(examId);
    const avail = candidatePool.length;
    const req = Math.max(1, parseInt(digits, 10) || 1);
    const eff = Math.min(req, Math.max(0, avail));
    const btn = document.querySelector('[data-action="start-configured-test"] span');
    if (btn) {
      btn.textContent = eff > 0 ? `Iniciar (${eff} preguntas)` : 'Sin preguntas disponibles';
    }
    const helper = document.getElementById('cfg-random-helper');
    if (helper) {
      const winSize = eff > 0 ? Math.min(eff * 2, avail) : 0;
      helper.textContent = state.config.recentFirst
        ? state.config.randomizeSelection
          ? eff > 0
            ? `Mezcla las ${winSize} más recientes (ventana 2×) y saca ${eff} al azar.`
            : 'Mezcla el doble de las preguntas pedidas más recientes (ventana 2×).'
          : eff > 0
            ? `Saca exactamente las ${eff} más recientes en orden de mayor a menor nº.`
            : 'Saca exactamente las X preguntas más recientes en orden descendente.'
        : state.config.randomizeSelection
          ? eff > 0
            ? `Selecciona ${eff} preguntas al azar.`
            : 'Selecciona las preguntas al azar.'
          : eff > 0
            ? `Saca las primeras ${eff} en orden numérico ascendente.`
            : 'Saca las primeras X en orden numérico ascendente.';
    }
  } else if (target?.id === 'pr-token-input' && state.modalPayload) {
    state.modalPayload.githubToken = target.value;
  } else if (
    (target?.id === 'import-exam-title' || target?.id === 'import-exam-code') &&
    state.modal === 'import_exam' &&
    state.modalPayload
  ) {
    if (target.id === 'import-exam-title') state.modalPayload.title = target.value;
    if (target.id === 'import-exam-code') state.modalPayload.shortCode = target.value;
    const seed = state.modalPayload.title || state.modalPayload.shortCode || 'nuevo-examen';
    const clean = buildExamBranchName(seed, { commentsOnly: false });
    const previewCode = document.getElementById('pr-branch-preview-code');
    if (previewCode) {
      previewCode.textContent = clean;
    }
  }
});

document.addEventListener('keydown', (e) => {
  if (state.modal) {
    if (e.key === 'Escape' && !state.modalPayload?.submitting) {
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

async function applyActiveProfile(user, options = {}) {
  const { syncCloud = true } = options;
  const nextProfileId = normalizeProfileId(user?.uid);
  const prevProfileId = state.activeProfileId;

  if (options.savePrevious !== false && prevProfileId) {
    saveStorage();
  }

  detachCloudListeners();
  state.currentUser = user || null;
  state.activeProfileId = nextProfileId;
  state.activeSessionId = null;
  state.bank = null;
  state.commentsByQuestion = new Map();
  state.hasImportedCommentsOverride = false;
  state.commentsUi = { expanded: {}, sort: {}, onlyWithChoice: {}, limit: {} };
  state.expandedSummaryQuestions = {};
  state.config.error = null;
  state.syncStatus = { kind: 'idle', summary: '', timestamp: 0, error: '' };
  if (state.modal && state.modal !== 'sync') {
    state.modal = null;
    state.modalPayload = null;
  }

  const profileData = loadProfileData(nextProfileId);
  state.progressByQuestion = profileData.progressByQuestion;
  state.sessionsById = profileData.sessionsById;
  state.reportsById = profileData.reportsById;
  state.selectedExamId = profileData.selectedExamId;

  const allIds = new Set(getAllExams().map((e) => e.id));
  if (state.selectedExamId && allIds.has(state.selectedExamId)) {
    try {
      await loadExamById(state.selectedExamId);
      state.route = 'home';
    } catch {
      state.selectedExamId = null;
      state.bank = null;
      state.route = 'exams';
    }
  } else {
    state.selectedExamId = null;
    state.route = 'exams';
  }

  render({ scrollTop: true });

  if (user?.uid && syncCloud) {
    await syncWithCloud();
    attachCloudListeners(user.uid);
  }
}

async function init() {
  let resolveInitialAuth = null;
  let initialResolved = false;
  const initialAuthPromise = new Promise((resolve) => {
    resolveInitialAuth = (user) => {
      if (!initialResolved) {
        initialResolved = true;
        resolve(user || null);
      }
    };
  });
  const authFallbackTimer = setTimeout(() => {
    if (resolveInitialAuth) resolveInitialAuth(null);
  }, 2500);

  let authInitComplete = false;
  subscribeAuthState(async (user) => {
    if (!authInitComplete) {
      resolveInitialAuth(user || null);
      return;
    }
    const prevUid = state.currentUser?.uid || null;
    const nextUid = user?.uid || null;
    if (prevUid !== nextUid) {
      await applyActiveProfile(user, { savePrevious: true, syncCloud: true });
    }
  });

  try {
    const [resCatalog] = await Promise.all([
      fetch('./exams/catalog.json'),
      checkRedirectSignIn(),
    ]);
    if (!resCatalog.ok) {
      throw new Error('No se pudo descargar el catálogo de exámenes.');
    }
    state.bundledCatalog = await resCatalog.json();

    const initialUser = await initialAuthPromise;
    clearTimeout(authFallbackTimer);
    authInitComplete = true;

    const initialProfileId = normalizeProfileId(initialUser?.uid);
    migrateLegacyFlatStorageOnce(initialProfileId);

    state.currentUser = initialUser;
    state.activeProfileId = initialProfileId;
    const profileData = loadProfileData(initialProfileId);
    state.progressByQuestion = profileData.progressByQuestion;
    state.sessionsById = profileData.sessionsById;
    state.reportsById = profileData.reportsById;
    state.selectedExamId = profileData.selectedExamId;

    await reconcileCustomExamsWithCatalog();

    const allIds = new Set(getAllExams().map((e) => e.id));
    if (state.selectedExamId && allIds.has(state.selectedExamId)) {
      await loadExamById(state.selectedExamId);
      state.route = 'home';
    } else {
      state.selectedExamId = null;
      state.route = 'exams';
    }

    state.isLoading = false;
    state.loadError = null;
    render();

    if (initialUser?.uid) {
      await syncWithCloud();
      attachCloudListeners(initialUser.uid);
    }
  } catch (err) {
    clearTimeout(authFallbackTimer);
    authInitComplete = true;
    state.isLoading = false;
    state.loadError =
      window.location.protocol === 'file:'
        ? 'Estás abriendo index.html directamente desde file://. Publícalo en GitHub Pages o ábrelo con un servidor HTTP local (por ejemplo: npx serve docs).'
        : err?.message || 'Error cargando los exámenes.';
    render();
  }
}

init();
