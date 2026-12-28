import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {
  buildQuestionBank,
  computeAutomaticOutcomeRecord,
  computeManualOverrideRecord,
  isInFailedPool,
  isSelectionCorrect,
  isUnanswered,
  ManualOverride,
  mergeProgressMaps,
  mergeSessionsMaps,
  QuestionOutcomeStatus,
} from './domain.js';

test('web domain loads bilingual JSON assets with exact Android parity', () => {
  const rawEn = JSON.parse(fs.readFileSync(new URL('./data/questions_en.json', import.meta.url), 'utf8'));
  const rawEs = JSON.parse(fs.readFileSync(new URL('./data/questions_es.json', import.meta.url), 'utf8'));
  const summary = buildQuestionBank(rawEn, rawEs);

  assert.equal(summary.totalRawCount, 334);
  assert.equal(summary.eligibleQuestions.length, 325);
  assert.equal(summary.tiedCount, 8);
  assert.equal(summary.noVotesCount, 1);

  const q59 = summary.questionsByNumber.get(59);
  assert.ok(q59);
  assert.equal(q59.primaryWinnerAnswer, 'C');
  assert.deepEqual(q59.communityVotes.map((v) => v.answerKey), ['C', 'A', 'D']);

  const q96 = summary.questionsByNumber.get(96);
  assert.ok(q96);
  assert.equal(q96.isMultiSelect, true);
  assert.equal(isSelectionCorrect(q96, 'EB'), true);
  assert.equal(isSelectionCorrect(q96, 'BC'), false);
});

test('web unanswered, failed pool, manual override, and LWW merge match Android', () => {
  assert.equal(isUnanswered(null), true);

  const ok = computeAutomaticOutcomeRecord(59, null, true, 1000);
  assert.equal(ok.currentStatus, QuestionOutcomeStatus.CORRECT);
  assert.equal(isUnanswered(ok), false);
  assert.equal(isInFailedPool(ok), false);

  const forcedFail = computeManualOverrideRecord(59, ok, ManualOverride.FORCED_FAILED, 2000);
  assert.equal(isInFailedPool(forcedFail), true);
  assert.equal(isUnanswered(forcedFail), false);

  const localProgress = { '59': ok };
  const remoteProgress = { '59': forcedFail };
  const mergedP = mergeProgressMaps(localProgress, remoteProgress);
  assert.equal(mergedP.merged['59'].manualOverride, ManualOverride.FORCED_FAILED);
  assert.equal(mergedP.pulledCount, 1);

  const localSess = {
    sess_1: { sessionId: 'sess_1', currentIndex: 1, completed: false, clientUpdatedAt: 1000 },
  };
  const remoteSess = {
    sess_1: { sessionId: 'sess_1', currentIndex: 4, completed: true, clientUpdatedAt: 2000 },
  };
  const mergedS = mergeSessionsMaps(localSess, remoteSess);
  assert.equal(mergedS.merged.sess_1.completed, true);
  assert.equal(mergedS.merged.sess_1.currentIndex, 4);
});
