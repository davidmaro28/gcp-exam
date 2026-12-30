// Pure domain logic (1:1 port of QuestionEvaluation.kt & AceRepository LWW sync merge)

export const TestMode = Object.freeze({
  PRACTICE: 'PRACTICE',
  EXAM: 'EXAM',
});

export const PoolType = Object.freeze({
  ALL: 'ALL',
  FAILED_ONLY: 'FAILED_ONLY',
  UNANSWERED_ONLY: 'UNANSWERED_ONLY',
});

export const SelectionType = Object.freeze({
  RANDOM: 'RANDOM',
  ALL_QUESTIONS: 'ALL_QUESTIONS',
});

export const DisplayLanguage = Object.freeze({
  EN: 'EN',
  ES: 'ES',
});

export const QuestionOutcomeStatus = Object.freeze({
  UNSEEN: 'UNSEEN',
  CORRECT: 'CORRECT',
  FAILED: 'FAILED',
});

export const ManualOverride = Object.freeze({
  NONE: 'NONE',
  FORCED_FAILED: 'FORCED_FAILED',
  FORCED_CORRECT: 'FORCED_CORRECT',
});

export const AffectedTranslationPart = Object.freeze({
  QUESTION: 'QUESTION',
  OPTIONS: 'OPTIONS',
  BOTH: 'BOTH',
});

export const TranslationReportStatus = Object.freeze({
  OPEN: 'OPEN',
  REVIEWED: 'REVIEWED',
});

export const TEST_MODE_META = {
  PRACTICE: {
    labelEs: 'Modo Práctica',
    descriptionEs: 'Ves al instante si acertaste, los votos de la comunidad y puedes marcar como fallida o correcta.',
  },
  EXAM: {
    labelEs: 'Modo Examen',
    descriptionEs: 'Responde todo el test sin pistas; al finalizar revisas aciertos, comunidad y marcas manuales.',
  },
};

export const POOL_LABELS_ES = {
  ALL: 'Todo el banco',
  FAILED_ONLY: 'Solo falladas',
  UNANSWERED_ONLY: 'Solo no contestadas',
};

export const PART_LABELS_ES = {
  QUESTION: 'Enunciado',
  OPTIONS: 'Opciones',
  BOTH: 'Enunciado y opciones',
};

const EXTERNAL_XML_REGEX = /\[sampleXML\/[^\]]+\]/i;

export function sanitizeExamId(raw) {
  const cleaned = String(raw || '')
    .trim()
    .toLowerCase()
    .replace(/[\s.]+/g, '_')
    .replace(/[^a-z0-9_-]/g, '')
    .replace(/^_+|_+$/g, '')
    .slice(0, 40);
  return cleaned || `exam_${String(Date.now()).slice(-6)}`;
}

export function normalizeExamTitle(raw) {
  return String(raw || '')
    .trim()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

export function findMatchingBundledExam(customExam, bundledCatalog = []) {
  if (!customExam || !Array.isArray(bundledCatalog)) return null;
  const customId = String(customExam.id || '').trim().toLowerCase();
  const customCode = String(customExam.shortCode || '').trim().toLowerCase();
  const customTitle = normalizeExamTitle(customExam.title);

  const byId = bundledCatalog.find((b) => String(b?.id || '').trim().toLowerCase() === customId);
  if (byId) return byId;

  if (!customCode || !customTitle) return null;
  return (
    bundledCatalog.find((b) => {
      const bCode = String(b?.shortCode || '').trim().toLowerCase();
      const bTitle = normalizeExamTitle(b?.title);
      return bCode === customCode && bTitle === customTitle;
    }) || null
  );
}

export function deduplicateExamList(bundledCatalog = [], customExams = []) {
  const bundled = Array.isArray(bundledCatalog) ? bundledCatalog : [];
  const bundledIds = new Set(bundled.map((b) => String(b?.id || '').trim().toLowerCase()));
  const filteredCustom = (Array.isArray(customExams) ? customExams : []).filter((c) => {
    const cid = String(c?.id || '').trim().toLowerCase();
    if (!cid || bundledIds.has(cid)) return false;
    return !findMatchingBundledExam(c, bundled);
  });
  return [...bundled, ...filteredCustom];
}

export function migrateExamIdInStateMaps({
  fromExamId,
  toExamId,
  progressByQuestion = {},
  sessionsById = {},
  reportsById = {},
  selectedExamId = null,
}) {
  if (!fromExamId || !toExamId || fromExamId === toExamId) {
    return {
      progressByQuestion,
      sessionsById,
      reportsById,
      selectedExamId,
      changed: false,
    };
  }

  let changed = false;
  const nextProgress = {};
  for (const [key, rec] of Object.entries(progressByQuestion)) {
    if (!rec || typeof rec !== 'object') continue;
    const recExam = String(rec.examId || 'ace').trim() || 'ace';
    const targetExam = recExam === fromExamId ? toExamId : recExam;
    if (recExam === fromExamId) changed = true;
    const qNum = Number(rec.questionNumber);
    const targetKey = Number.isFinite(qNum) ? progressStorageKey(targetExam, qNum) : key;
    const candidate = { ...rec, examId: targetExam };
    const existing = nextProgress[targetKey];
    if (!existing || Number(candidate.clientUpdatedAt || 0) >= Number(existing.clientUpdatedAt || 0)) {
      nextProgress[targetKey] = candidate;
    }
  }

  const nextSessions = {};
  for (const [sid, sess] of Object.entries(sessionsById)) {
    if (!sess || typeof sess !== 'object') continue;
    const sExam = String(sess.examId || 'ace').trim() || 'ace';
    if (sExam === fromExamId) changed = true;
    nextSessions[sid] = sExam === fromExamId ? { ...sess, examId: toExamId } : sess;
  }

  const nextReports = {};
  for (const [rid, rep] of Object.entries(reportsById)) {
    if (!rep || typeof rep !== 'object') continue;
    const rExam = String(rep.examId || 'ace').trim() || 'ace';
    if (rExam === fromExamId) changed = true;
    nextReports[rid] = rExam === fromExamId ? { ...rep, examId: toExamId } : rep;
  }

  const nextSelected = selectedExamId === fromExamId ? toExamId : selectedExamId;
  if (nextSelected !== selectedExamId) changed = true;

  return {
    progressByQuestion: nextProgress,
    sessionsById: nextSessions,
    reportsById: nextReports,
    selectedExamId: nextSelected,
    changed,
  };
}

export function progressStorageKey(examId, questionNumber) {
  const eid = String(examId || 'ace').trim() || 'ace';
  return `${eid}::${Math.trunc(Number(questionNumber))}`;
}

export function decodeHtmlEntities(input) {
  const raw = String(input ?? '');
  if (!raw.includes('&')) return raw;
  let text = raw
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&#39;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&nbsp;/g, ' ');
  text = text.replace(/&#(x?[0-9a-fA-F]+);/g, (match, codeRaw) => {
    const codePoint = codeRaw.toLowerCase().startsWith('x')
      ? parseInt(codeRaw.slice(1), 16)
      : parseInt(codeRaw, 10);
    if (Number.isFinite(codePoint) && codePoint > 0 && codePoint <= 0x10ffff) {
      return String.fromCodePoint(codePoint);
    }
    return match;
  });
  return text.replace(/&amp;/g, '&');
}

export function parseUpvotesCount(raw) {
  if (!raw) return 0;
  const m = String(raw).match(/\d+/);
  return m ? parseInt(m[0], 10) : 0;
}

export function parseCommentsJson(input) {
  let rawMap = null;
  if (typeof input === 'string') {
    const trimmed = input.trim();
    if (!trimmed) return new Map();
    rawMap = JSON.parse(trimmed);
  } else if (input && typeof input === 'object' && !Array.isArray(input)) {
    rawMap = input;
  } else {
    return new Map();
  }

  if (!rawMap || typeof rawMap !== 'object' || Array.isArray(rawMap)) {
    throw new Error('El archivo de comentarios debe ser un objeto JSON indexado por número de pregunta.');
  }

  const result = new Map();
  for (const [key, items] of Object.entries(rawMap)) {
    const qNum = parseInt(String(key).trim(), 10);
    if (!Number.isFinite(qNum) || !Array.isArray(items)) continue;
    const mapped = items.map((raw, idx) => {
      const count = parseUpvotesCount(raw?.upvotes);
      return {
        id: String(raw?.id || `${qNum}_${idx}`),
        author: String(raw?.author || '').trim() || 'Anónimo',
        date: String(raw?.date || '').trim(),
        text: decodeHtmlEntities(String(raw?.text || '')).trim(),
        selectedAnswers: Array.isArray(raw?.selected)
          ? raw.selected.map((s) => String(s || '').trim().toUpperCase()).filter(Boolean)
          : [],
        upvotesCount: count,
        upvotesLabel: String(raw?.upvotes || '').trim() || String(count),
        isReply: Boolean(raw?.reply),
      };
    });
    result.set(qNum, mapped);
  }
  return result;
}

export function buildQuestionBank(rawEn = [], rawEs = [], examId = 'ace') {
  const esList = Array.isArray(rawEs) ? rawEs : [];
  const esByNumber = new Map();
  for (const item of esList) {
    esByNumber.set(Number(item.number), item);
  }

  const eligible = [];
  const excluded = [];
  const sortedEn = [...rawEn].sort((a, b) => Number(a.number) - Number(b.number));

  for (const itemEn of sortedEn) {
    const number = Number(itemEn.number);
    const votes = itemEn.community || {};
    const sortedVotes = Object.entries(votes).sort((a, b) => {
      if (b[1] !== a[1]) return b[1] - a[1];
      return a[0].localeCompare(b[0]);
    });

    const maxVotes = sortedVotes.length > 0 ? Number(sortedVotes[0][1]) : 0;
    const topCount = sortedVotes.filter(([, count]) => Number(count) === maxVotes && maxVotes > 0).length;
    const rawAccepted = Array.isArray(itemEn.acceptedAnswers) ? itemEn.acceptedAnswers : [];
    const normalizedAccepted = rawAccepted
      .map((a) => String(a).trim().toUpperCase())
      .filter((a) => a.length > 0);
    const hasExplicitAccepted = normalizedAccepted.length > 0;

    const isNoVotes =
      Boolean(itemEn.noVotes) ||
      (sortedVotes.length === 0 && !hasExplicitAccepted) ||
      (sortedVotes.length > 0 && maxVotes <= 0 && !hasExplicitAccepted);
    const isTie = !isNoVotes && (Boolean(itemEn.hasTie) || topCount > 1);

    if (isNoVotes) {
      excluded.push({
        number,
        reason: 'NO_VOTES',
        summaryVotes: 'Sin votos',
      });
      continue;
    }

    if (isTie) {
      const tieSummary = sortedVotes
        .filter(([, count]) => Number(count) === maxVotes)
        .map(([key, count]) => `${key}:${count}`)
        .join(' vs ');
      excluded.push({
        number,
        reason: 'TIE',
        summaryVotes: tieSummary,
      });
      continue;
    }

    const topWinnerKey = sortedVotes.length > 0 ? String(sortedVotes[0][0]).trim().toUpperCase() : '';
    const finalAccepted = hasExplicitAccepted
      ? normalizedAccepted
      : topWinnerKey
        ? [topWinnerKey]
        : [];

    const sumVotes = sortedVotes.reduce((acc, [, c]) => acc + Number(c), 0);
    const totalVotes = Math.max(1, sumVotes);
    const communityVotes = sortedVotes.map(([key, count]) => {
      const cleanKey = String(key).trim().toUpperCase();
      const votesNum = Number(count);
      return {
        answerKey: cleanKey,
        votes: votesNum,
        sharePercent: votesNum / totalVotes,
        isTopWinner: cleanKey === topWinnerKey || finalAccepted.includes(cleanKey),
      };
    });

    const itemEs = esByNumber.get(number);
    const esChoiceMap = new Map();
    for (const ch of itemEs?.choices || []) {
      esChoiceMap.set(String(ch.key).trim().toUpperCase(), String(ch.text || '').trim());
    }

    const choices = (itemEn.choices || []).map((chEn) => {
      const cleanKey = String(chEn.key).trim().toUpperCase();
      const textEn = String(chEn.text || '').trim();
      const textEs = esChoiceMap.get(cleanKey);
      return {
        key: cleanKey,
        textEn,
        textEs: textEs && textEs.length > 0 ? textEs : textEn,
      };
    });

    const expectedLen = Math.max(1, ...finalAccepted.map((a) => a.length));
    const textEn = String(itemEn.text || '').trim();
    const textEsRaw = String(itemEs?.text || '').trim();
    const mentionsChooseTwo = /choose two/i.test(textEn);

    eligible.push({
      number,
      topic: String(itemEn.topic || '1'),
      sourceUrl: String(itemEn.sourceUrl || ''),
      textEn,
      textEs: textEsRaw.length > 0 ? textEsRaw : textEn,
      choices,
      communityVotes,
      totalCommunityVotes: sumVotes,
      acceptedAnswers: finalAccepted,
      primaryWinnerAnswer: finalAccepted[0] || topWinnerKey,
      commentsCount: Number(itemEn.commentsCount || 0),
      requiredSelectionCount: expectedLen,
      isMultiSelect: expectedLen > 1,
      hasExternalDiagramPlaceholder: EXTERNAL_XML_REGEX.test(textEn),
      hasMultiPromptSingleVoteNote: mentionsChooseTwo && expectedLen === 1,
    });
  }

  const questionsByNumber = new Map(eligible.map((q) => [q.number, q]));
  return {
    examId,
    eligibleQuestions: eligible,
    questionsByNumber,
    excludedQuestions: excluded.sort((a, b) => a.number - b.number),
    totalRawCount: rawEn.length,
    hasSpanishTranslation: esList.length > 0,
    tiedCount: excluded.filter((e) => e.reason === 'TIE').length,
    noVotesCount: excluded.filter((e) => e.reason === 'NO_VOTES').length,
  };
}

export function normalizeSelection(letters) {
  const unique = new Set(
    Array.from(letters || [])
      .map((l) => String(l).trim().toUpperCase())
      .filter((l) => l.length > 0)
  );
  return Array.from(unique).sort().join('');
}

export function selectionToSet(normalized) {
  if (!normalized) return new Set();
  const clean = String(normalized).trim().toUpperCase();
  const set = new Set();
  for (const ch of clean) {
    if (ch.trim()) set.add(ch);
  }
  return set;
}

export function isSelectionCorrect(question, selectedNormalized) {
  const clean = normalizeSelection(selectionToSet(selectedNormalized));
  if (!clean) return false;
  return (question.acceptedAnswers || []).some(
    (accepted) => normalizeSelection(selectionToSet(accepted)) === clean
  );
}

export function parseManualOverride(raw) {
  return Object.values(ManualOverride).includes(raw) ? raw : ManualOverride.NONE;
}

export function parseStatus(raw) {
  return Object.values(QuestionOutcomeStatus).includes(raw) ? raw : QuestionOutcomeStatus.UNSEEN;
}

export function isInFailedPool(progress) {
  if (!progress) return false;
  const override = parseManualOverride(progress.manualOverride);
  if (override === ManualOverride.FORCED_FAILED) return true;
  if (override === ManualOverride.FORCED_CORRECT) return false;
  const status = parseStatus(progress.currentStatus);
  return Boolean(progress.everFailed) || status === QuestionOutcomeStatus.FAILED;
}

export function isUnanswered(progress) {
  if (!progress) return true;
  const override = parseManualOverride(progress.manualOverride);
  const status = parseStatus(progress.currentStatus);
  return (
    Number(progress.attempts || 0) === 0 &&
    override === ManualOverride.NONE &&
    status === QuestionOutcomeStatus.UNSEEN
  );
}

export function effectiveStatus(progress) {
  if (!progress) return QuestionOutcomeStatus.UNSEEN;
  const override = parseManualOverride(progress.manualOverride);
  if (override === ManualOverride.FORCED_FAILED) return QuestionOutcomeStatus.FAILED;
  if (override === ManualOverride.FORCED_CORRECT) return QuestionOutcomeStatus.CORRECT;
  return parseStatus(progress.currentStatus);
}

export function normalizeTopicId(raw) {
  const clean = String(raw ?? '').trim();
  return clean || '1';
}

export function extractAvailableTopics(questions = []) {
  const set = new Set();
  for (const q of questions || []) {
    set.add(normalizeTopicId(q?.topic));
  }
  return Array.from(set).sort((a, b) => {
    const na = /^\d+$/.test(a) ? parseInt(a, 10) : NaN;
    const nb = /^\d+$/.test(b) ? parseInt(b, 10) : NaN;
    if (Number.isFinite(na) && Number.isFinite(nb)) return na - nb;
    if (Number.isFinite(na)) return -1;
    if (Number.isFinite(nb)) return 1;
    return a.localeCompare(b);
  });
}

export function filterQuestionsByTopics(questions = [], selectedTopics = []) {
  const topicSet = new Set(Array.from(selectedTopics || []).map(normalizeTopicId));
  if (topicSet.size === 0) return Array.isArray(questions) ? [...questions] : [];
  return (questions || []).filter((q) => topicSet.has(normalizeTopicId(q?.topic)));
}

export function defaultShuffleArray(arr) {
  const copy = [...arr];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

export function selectQuestionsForSession({
  candidatePool = [],
  selectionType = SelectionType.RANDOM,
  requestedCount = 25,
  shuffleAllQuestions = false,
  recentFirst = false,
  randomizeSelection = true,
  shuffleFn = defaultShuffleArray,
} = {}) {
  if (!Array.isArray(candidatePool) || candidatePool.length === 0) return [];
  const orderedPool = [...candidatePool].sort((a, b) =>
    recentFirst ? Number(b.number) - Number(a.number) : Number(a.number) - Number(b.number)
  );

  if (selectionType === SelectionType.ALL_QUESTIONS) {
    return shuffleAllQuestions ? shuffleFn(orderedPool) : orderedPool;
  }

  const capped = Math.max(1, Math.min(Math.trunc(Number(requestedCount) || 1), orderedPool.length));
  if (recentFirst) {
    if (randomizeSelection) {
      const windowSize = Math.min(capped * 2, orderedPool.length);
      return shuffleFn(orderedPool.slice(0, windowSize)).slice(0, capped);
    }
    return orderedPool.slice(0, capped);
  }
  return randomizeSelection ? shuffleFn(orderedPool).slice(0, capped) : orderedPool.slice(0, capped);
}

export function computeAutomaticOutcomeRecord(questionNumber, existing, isCorrect, now, examId = 'ace') {
  const prevOverride = parseManualOverride(existing?.manualOverride);
  let nextOverride = prevOverride;
  if (!isCorrect) {
    nextOverride = ManualOverride.NONE;
  } else if (prevOverride === ManualOverride.FORCED_FAILED) {
    nextOverride = ManualOverride.FORCED_FAILED;
  }

  let nextStatus = QuestionOutcomeStatus.CORRECT;
  if (!isCorrect || nextOverride === ManualOverride.FORCED_FAILED) {
    nextStatus = QuestionOutcomeStatus.FAILED;
  }

  return {
    examId: String(existing?.examId || examId || 'ace'),
    questionNumber,
    everFailed: Boolean(existing?.everFailed) || !isCorrect,
    currentStatus: nextStatus,
    manualOverride: nextOverride,
    attempts: Number(existing?.attempts || 0) + 1,
    correctCount: Number(existing?.correctCount || 0) + (isCorrect ? 1 : 0),
    clientUpdatedAt: now,
  };
}

export function computeManualOverrideRecord(questionNumber, existing, override, now, examId = 'ace') {
  const resolvedExamId = String(existing?.examId || examId || 'ace');
  if (override === ManualOverride.FORCED_FAILED) {
    return {
      examId: resolvedExamId,
      questionNumber,
      everFailed: true,
      currentStatus: QuestionOutcomeStatus.FAILED,
      manualOverride: ManualOverride.FORCED_FAILED,
      attempts: Number(existing?.attempts || 0),
      correctCount: Number(existing?.correctCount || 0),
      clientUpdatedAt: now,
    };
  }
  if (override === ManualOverride.FORCED_CORRECT) {
    return {
      examId: resolvedExamId,
      questionNumber,
      everFailed: Boolean(existing?.everFailed),
      currentStatus: QuestionOutcomeStatus.CORRECT,
      manualOverride: ManualOverride.FORCED_CORRECT,
      attempts: Number(existing?.attempts || 0),
      correctCount: Number(existing?.correctCount || 0),
      clientUpdatedAt: now,
    };
  }
  return {
    examId: resolvedExamId,
    questionNumber,
    everFailed: Boolean(existing?.everFailed),
    currentStatus: existing?.currentStatus || QuestionOutcomeStatus.UNSEEN,
    manualOverride: ManualOverride.NONE,
    attempts: Number(existing?.attempts || 0),
    correctCount: Number(existing?.correctCount || 0),
    clientUpdatedAt: now,
  };
}

export function mergeProgressMaps(localMap = {}, remoteMap = {}) {
  const merged = {};
  const toPush = [];
  let pulledCount = 0;

  const keys = new Set([...Object.keys(localMap), ...Object.keys(remoteMap)]);
  for (const key of keys) {
    const local = localMap[key] || null;
    const remote = remoteMap[key] || null;
    if (!local && remote) {
      merged[key] = remote;
      pulledCount++;
    } else if (local && !remote) {
      merged[key] = local;
      toPush.push(local);
    } else if (local && remote) {
      if (Number(remote.clientUpdatedAt || 0) > Number(local.clientUpdatedAt || 0)) {
        merged[key] = remote;
        pulledCount++;
      } else {
        merged[key] = local;
        if (Number(local.clientUpdatedAt || 0) > Number(remote.clientUpdatedAt || 0)) {
          toPush.push(local);
        }
      }
    }
  }
  return { merged, toPush, pulledCount };
}

export function mergeSessionsMaps(localMap = {}, remoteMap = {}) {
  const merged = {};
  const toPush = [];
  let pulledCount = 0;

  const keys = new Set([...Object.keys(localMap), ...Object.keys(remoteMap)]);
  for (const id of keys) {
    const local = localMap[id] || null;
    const remote = remoteMap[id] || null;
    if (!local && remote) {
      merged[id] = remote;
      pulledCount++;
    } else if (local && !remote) {
      merged[id] = local;
      toPush.push(local);
    } else if (local && remote) {
      if (remote.completed && !local.completed) {
        merged[id] = remote;
        pulledCount++;
      } else if (Number(remote.clientUpdatedAt || 0) > Number(local.clientUpdatedAt || 0)) {
        merged[id] = remote;
        pulledCount++;
      } else {
        merged[id] = local;
        if (Number(local.clientUpdatedAt || 0) > Number(remote.clientUpdatedAt || 0) && !remote.completed) {
          toPush.push(local);
        }
      }
    }
  }
  return { merged, toPush, pulledCount };
}

export function mergeReportsMaps(localMap = {}, remoteMap = {}) {
  const merged = {};
  const toPush = [];
  let pulledCount = 0;

  const keys = new Set([...Object.keys(localMap), ...Object.keys(remoteMap)]);
  for (const id of keys) {
    const local = localMap[id] || null;
    const remote = remoteMap[id] || null;
    if (!local && remote) {
      merged[id] = remote;
      pulledCount++;
    } else if (local && !remote) {
      merged[id] = local;
      toPush.push(local);
    } else if (local && remote) {
      if (remote.status === 'REVIEWED' && local.status !== 'REVIEWED') {
        merged[id] = remote;
        pulledCount++;
      } else if (Number(remote.clientUpdatedAt || 0) > Number(local.clientUpdatedAt || 0)) {
        merged[id] = remote;
        pulledCount++;
      } else {
        merged[id] = local;
        if (Number(local.clientUpdatedAt || 0) > Number(remote.clientUpdatedAt || 0) && remote.status !== 'REVIEWED') {
          toPush.push(local);
        }
      }
    }
  }
  return { merged, toPush, pulledCount };
}

export function buildTranslationExportJson(reports = []) {
  const sorted = [...reports].sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0));
  return JSON.stringify(
    sorted.map((r) => ({
      reportId: r.reportId,
      examId: r.examId || 'ace',
      questionNumber: r.questionNumber,
      affectedPart: r.affectedPart,
      status: r.status,
      userNote: r.userNote || '',
      questionTextEn: r.questionTextEn,
      questionTextEs: r.questionTextEs,
      optionsEn: r.optionsSnapshotEn,
      optionsEs: r.optionsSnapshotEs,
      createdAt: r.createdAt,
    })),
    null,
    2
  );
}
