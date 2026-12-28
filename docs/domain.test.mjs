import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {
  buildQuestionBank,
  computeAutomaticOutcomeRecord,
  computeManualOverrideRecord,
  decodeHtmlEntities,
  isInFailedPool,
  isSelectionCorrect,
  isUnanswered,
  ManualOverride,
  mergeProgressMaps,
  mergeSessionsMaps,
  parseCommentsJson,
  parseUpvotesCount,
  progressStorageKey,
  QuestionOutcomeStatus,
  sanitizeExamId,
} from './domain.js';

test('web domain loads bilingual JSON assets with exact Android parity', () => {
  const rawEn = JSON.parse(fs.readFileSync(new URL('./exams/ace/questions_en.json', import.meta.url), 'utf8'));
  const rawEs = JSON.parse(fs.readFileSync(new URL('./exams/ace/questions_es.json', import.meta.url), 'utf8'));
  const summary = buildQuestionBank(rawEn, rawEs, 'ace');

  assert.equal(summary.examId, 'ace');
  assert.equal(summary.hasSpanishTranslation, true);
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

test('web parses comments.txt, html entities, upvotes, and supports single-language custom exams', () => {
  const rawComments = fs.readFileSync(new URL('./exams/ace/comments.txt', import.meta.url), 'utf8');
  const commentsMap = parseCommentsJson(rawComments);
  assert.ok(commentsMap.get(1)?.length > 0);
  assert.ok(commentsMap.get(2)?.length > 0);

  assert.equal(parseUpvotesCount('89 times'), 89);
  assert.equal(parseUpvotesCount(''), 0);
  assert.equal(decodeHtmlEntities('A &quot;B&quot; &amp; C&#39;s &lt;ok&gt;'), 'A "B" & C\'s <ok>');
  assert.equal(sanitizeExamId('GCP PCA 2025!'), 'gcp_pca_2025');

  const customBank = buildQuestionBank(
    [
      {
        number: 1,
        text: 'Which storage fits cold archive?',
        choices: [
          { key: 'A', text: 'Archive Storage' },
          { key: 'B', text: 'Filestore' },
        ],
        community: {},
        acceptedAnswers: ['A'],
      },
      {
        number: 2,
        text: 'No votes and no accepted answer',
        choices: [{ key: 'A', text: 'Option A' }],
        community: {},
        acceptedAnswers: [],
      },
    ],
    [],
    'pca'
  );

  assert.equal(customBank.examId, 'pca');
  assert.equal(customBank.hasSpanishTranslation, false);
  assert.equal(customBank.eligibleQuestions.length, 1);
  assert.equal(customBank.noVotesCount, 1);
  assert.equal(customBank.questionsByNumber.get(1)?.primaryWinnerAnswer, 'A');
  assert.equal(customBank.questionsByNumber.get(1)?.textEs, 'Which storage fits cold archive?');
});

test('web unanswered, failed pool, manual override, and multi-exam LWW merge match Android', () => {
  assert.equal(isUnanswered(null), true);

  const ok = computeAutomaticOutcomeRecord(59, null, true, 1000, 'ace');
  assert.equal(ok.examId, 'ace');
  assert.equal(ok.currentStatus, QuestionOutcomeStatus.CORRECT);
  assert.equal(isUnanswered(ok), false);
  assert.equal(isInFailedPool(ok), false);

  const forcedFail = computeManualOverrideRecord(59, ok, ManualOverride.FORCED_FAILED, 2000, 'ace');
  assert.equal(isInFailedPool(forcedFail), true);
  assert.equal(isUnanswered(forcedFail), false);

  const pcaOk = computeAutomaticOutcomeRecord(59, null, true, 1500, 'pca');
  const kAce = progressStorageKey('ace', 59);
  const kPca = progressStorageKey('pca', 59);

  const localProgress = { [kAce]: ok, [kPca]: pcaOk };
  const remoteProgress = { [kAce]: forcedFail };
  const mergedP = mergeProgressMaps(localProgress, remoteProgress);
  assert.equal(mergedP.merged[kAce].manualOverride, ManualOverride.FORCED_FAILED);
  assert.equal(mergedP.merged[kPca].examId, 'pca');
  assert.equal(mergedP.pulledCount, 1);
  assert.equal(mergedP.toPush.length, 1);

  const localSess = {
    sess_1: { sessionId: 'sess_1', examId: 'ace', currentIndex: 1, completed: false, clientUpdatedAt: 1000 },
  };
  const remoteSess = {
    sess_1: { sessionId: 'sess_1', examId: 'ace', currentIndex: 4, completed: true, clientUpdatedAt: 2000 },
  };
  const mergedS = mergeSessionsMaps(localSess, remoteSess);
  assert.equal(mergedS.merged.sess_1.completed, true);
  assert.equal(mergedS.merged.sess_1.currentIndex, 4);
});
