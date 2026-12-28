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
import {
  buildPrBundleEntries,
  buildZipBytes,
  mergeCatalogJson,
  parseRepoSlug,
  sanitizeBranchName,
} from './github-pr.js';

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

test('web parses comments.json, html entities, upvotes, and supports single-language custom exams', () => {
  const rawComments = fs.readFileSync(new URL('./exams/ace/comments.json', import.meta.url), 'utf8');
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

test('github-pr helpers sanitize branches, merge catalogs cleanly, and build valid PKZIP bundle', () => {
  assert.equal(sanitizeBranchName('  Professional Cloud Architect (ES)! '), 'professional-cloud-architect-es');
  assert.equal(sanitizeBranchName('Diseño / GCP'), 'diseno-gcp');
  assert.equal(sanitizeBranchName('///'), 'nuevo-examen');

  assert.deepEqual(parseRepoSlug('https://github.com/davidmaro28/ace-prep.git'), {
    owner: 'davidmaro28',
    repo: 'ace-prep',
    fullSlug: 'davidmaro28/ace-prep',
  });
  assert.throws(() => parseRepoSlug('davidmaro28/'));

  const baseCatalog = JSON.stringify([
    {
      id: 'ace',
      shortCode: 'ACE',
      title: 'Associate Cloud Engineer',
      provider: 'Google Cloud',
      description: 'Base',
      primaryLanguage: 'EN',
      secondaryLanguage: 'ES',
      questionsPath: './exams/ace/questions_en.json',
      questionsEsPath: './exams/ace/questions_es.json',
      commentsPath: './exams/ace/comments.json',
    },
  ]);

  const customEntry = {
    id: 'pca',
    shortCode: 'PCA',
    title: 'Professional Cloud Architect',
    provider: 'Google Cloud',
    description: 'Nuevo',
    primaryLanguage: 'EN',
    secondaryLanguage: 'ES',
    questionsEsPath: 'idb://questions_es',
    hasImportedCommentsOverride: true,
  };

  const mergedWeb = JSON.parse(mergeCatalogJson(baseCatalog, customEntry, true));
  assert.equal(mergedWeb.length, 2);
  assert.equal(mergedWeb[1].questionsPath, './exams/pca/questions_en.json');
  assert.equal(mergedWeb[1].commentsPath, './exams/pca/comments.json');

  // Re-merging existing id updates instead of duplicating
  const mergedAndroid = JSON.parse(mergeCatalogJson(JSON.stringify(mergedWeb), customEntry, false));
  assert.equal(mergedAndroid.length, 2);
  assert.equal(mergedAndroid[1].questionsPath, 'exams/pca/questions_en.json');

  const bundleEntries = buildPrBundleEntries({
    entry: customEntry,
    files: { questionsJson: '[]', questionsEsJson: '[]', commentsJson: '{}' },
    branchName: 'professional-cloud-architect',
    bundledCatalogText: baseCatalog,
  });
  assert.ok(bundleEntries.some((e) => e.path === 'docs/exams/pca/questions_en.json'));
  assert.ok(bundleEntries.some((e) => e.path === 'app/src/main/assets/exams/pca/questions_en.json'));
  assert.ok(bundleEntries.some((e) => e.path === 'README_PR.md'));

  const zipBytes = buildZipBytes(bundleEntries);
  // PKZIP local header magic "PK\x03\x04" and EOCD "PK\x05\x06"
  assert.equal(zipBytes[0], 0x50);
  assert.equal(zipBytes[1], 0x4b);
  assert.equal(zipBytes[2], 0x03);
  assert.equal(zipBytes[3], 0x04);
  const eocdOffset = zipBytes.length - 22;
  assert.equal(zipBytes[eocdOffset], 0x50);
  assert.equal(zipBytes[eocdOffset + 1], 0x4b);
  assert.equal(zipBytes[eocdOffset + 2], 0x05);
  assert.equal(zipBytes[eocdOffset + 3], 0x06);
});

