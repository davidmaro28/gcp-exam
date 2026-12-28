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

export function buildQuestionBank(rawEn = [], rawEs = []) {
  const esByNumber = new Map();
  for (const item of rawEs) {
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
    const isNoVotes = Boolean(itemEn.noVotes) || sortedVotes.length === 0 || maxVotes <= 0;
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

    const topWinnerKey = String(sortedVotes[0][0]).trim().toUpperCase();
    const rawAccepted = Array.isArray(itemEn.acceptedAnswers) ? itemEn.acceptedAnswers : [];
    const normalizedAccepted = rawAccepted
      .map((a) => String(a).trim().toUpperCase())
      .filter((a) => a.length > 0);
    const finalAccepted = normalizedAccepted.length > 0 ? normalizedAccepted : [topWinnerKey];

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
    eligibleQuestions: eligible,
    questionsByNumber,
    excludedQuestions: excluded.sort((a, b) => a.number - b.number),
    totalRawCount: rawEn.length,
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

export function computeAutomaticOutcomeRecord(questionNumber, existing, isCorrect, now) {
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
    questionNumber,
    everFailed: Boolean(existing?.everFailed) || !isCorrect,
    currentStatus: nextStatus,
    manualOverride: nextOverride,
    attempts: Number(existing?.attempts || 0) + 1,
    correctCount: Number(existing?.correctCount || 0) + (isCorrect ? 1 : 0),
    clientUpdatedAt: now,
  };
}

export function computeManualOverrideRecord(questionNumber, existing, override, now) {
  if (override === ManualOverride.FORCED_FAILED) {
    return {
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
