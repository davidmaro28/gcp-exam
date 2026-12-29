const FIXED_TARGET_REPO_SLUG = 'davidmaro28/gcp-exam';
const FIXED_TARGET_REPO_NAME = 'gcp-exam';

const KNOWN_BRANCH_PREFIXES = [
  'eng-asks&comments',
  'spa-asks&comments',
  'comments',
  'asks',
  'eng-asks',
  'spa-asks',
];

function sanitizeBranchSlug(raw, fallback = 'nuevo-examen') {
  const normalized = String(raw || '')
    .trim()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[\s._/]+/g, '-')
    .replace(/[^a-z0-9-]+/g, '-')
    .replace(/-{2,}/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 50)
    .replace(/-+$/g, '');
  return normalized || fallback;
}

export function sanitizeBranchName(raw) {
  const trimmed = String(raw || '').trim();
  const lower = trimmed.toLowerCase();
  for (const prefix of KNOWN_BRANCH_PREFIXES) {
    if (lower.startsWith(`${prefix}/`)) {
      const rest = trimmed.slice(prefix.length + 1);
      return `${prefix}/${sanitizeBranchSlug(rest, 'examen')}`;
    }
  }
  return sanitizeBranchSlug(trimmed, 'nuevo-examen');
}

export function resolveUpdateBranchPrefix({
  includeQuestionsEn = false,
  includeQuestionsEs = false,
  includeComments = false,
} = {}) {
  const e = Boolean(includeQuestionsEn);
  const s = Boolean(includeQuestionsEs);
  const c = Boolean(includeComments);
  if (e && s && c) return '';
  if (!e && !s && c) return 'comments';
  if (e && s && !c) return 'asks';
  if (e && !s && !c) return 'eng-asks';
  if (!e && s && !c) return 'spa-asks';
  if (e && !s && c) return 'eng-asks&comments';
  if (!e && s && c) return 'spa-asks&comments';
  return 'comments';
}

export function buildExamBranchName(
  examTitleOrId,
  {
    commentsOnly = false,
    includeQuestionsEn = null,
    includeQuestionsEs = null,
    includeComments = null,
  } = {}
) {
  const hasExplicitFlags =
    includeQuestionsEn !== null ||
    includeQuestionsEs !== null ||
    includeComments !== null;

  if (hasExplicitFlags) {
    const prefix = resolveUpdateBranchPrefix({
      includeQuestionsEn: Boolean(includeQuestionsEn),
      includeQuestionsEs: Boolean(includeQuestionsEs),
      includeComments: Boolean(includeComments),
    });
    const slug = sanitizeBranchSlug(examTitleOrId, prefix ? 'examen' : 'nuevo-examen');
    return prefix ? `${prefix}/${slug}` : slug;
  }

  const slug = sanitizeBranchSlug(examTitleOrId, commentsOnly ? 'examen' : 'nuevo-examen');
  return commentsOnly ? `comments/${slug}` : slug;
}

export function appendSequentialBranchSuffix(baseBranch, sequenceNumber) {
  if (!sequenceNumber || sequenceNumber <= 1) return baseBranch;
  const suffix = `-${sequenceNumber}`;
  const slashIdx = baseBranch.indexOf('/');
  if (slashIdx > 0) {
    const prefix = baseBranch.slice(0, slashIdx);
    const slug = baseBranch.slice(slashIdx + 1).slice(0, 48).replace(/-+$/g, '');
    return `${prefix}/${slug || 'examen'}${suffix}`;
  }
  const slug = baseBranch.slice(0, 48).replace(/-+$/g, '');
  return `${slug || 'nuevo-examen'}${suffix}`;
}

export function resolveNextSequentialBranch(desiredBranch, existingBranches = []) {
  const cleanDesired = sanitizeBranchName(desiredBranch);
  const existingSet = new Set(
    Array.from(existingBranches || [], (b) => String(b || '').trim().toLowerCase()).filter(Boolean)
  );
  if (!existingSet.has(cleanDesired.toLowerCase())) {
    return cleanDesired;
  }
  let seq = 2;
  while (seq <= 999) {
    const candidate = appendSequentialBranchSuffix(cleanDesired, seq);
    if (!existingSet.has(candidate.toLowerCase())) {
      return candidate;
    }
    seq++;
  }
  return appendSequentialBranchSuffix(cleanDesired, Date.now() % 100000);
}

export function mergeCatalogJson(
  existingCatalogJson,
  entry,
  isWeb,
  { includeEs = false, includeComments = false } = {}
) {
  let list = [];
  try {
    const trimmed = String(existingCatalogJson || '').trim();
    if (trimmed) {
      const parsed = JSON.parse(trimmed);
      if (Array.isArray(parsed)) list = parsed.filter((x) => x && typeof x === 'object');
    }
  } catch {
    list = [];
  }

  const existing = list.find((item) => item.id === entry.id) || null;
  const prefix = isWeb ? `./exams/${entry.id}` : `exams/${entry.id}`;
  const hasEs = Boolean(
    includeEs ||
    existing?.questionsEsPath ||
    existing?.secondaryLanguage ||
    entry.questionsEsPath ||
    entry.secondaryLanguage
  );
  const hasComments = Boolean(
    includeComments ||
    existing?.commentsPath ||
    entry.commentsPath ||
    entry.hasCommentsFile ||
    entry.hasImportedCommentsOverride
  );

  const newItem = {
    id: entry.id,
    shortCode: entry.shortCode || existing?.shortCode || entry.id.toUpperCase(),
    title: entry.title || existing?.title || entry.id,
    provider: entry.provider || existing?.provider || 'Comunidad',
    description: entry.description || existing?.description || '',
    primaryLanguage: entry.primaryLanguage || existing?.primaryLanguage || 'EN',
    secondaryLanguage: hasEs ? entry.secondaryLanguage || existing?.secondaryLanguage || 'ES' : null,
    questionsPath: `${prefix}/questions_en.json`,
    questionsEsPath: hasEs ? `${prefix}/questions_es.json` : null,
    commentsPath: hasComments ? `${prefix}/comments.json` : null,
  };

  const result = [];
  let replaced = false;
  for (const item of list) {
    if (item.id === entry.id) {
      result.push(newItem);
      replaced = true;
    } else {
      result.push(item);
    }
  }
  if (!replaced) result.push(newItem);
  return JSON.stringify(result, null, 2) + '\n';
}

// --- Zero-dependency PKZIP Store Builder (Works in Browser & Node.js) ---

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) {
      c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    table[n] = c >>> 0;
  }
  return table;
})();

function crc32(bytes) {
  let c = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) {
    c = CRC_TABLE[(c ^ bytes[i]) & 0xff] ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

export function buildZipBytes(entries) {
  const encoder = new TextEncoder();
  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const { path, content } of entries) {
    const nameBytes = encoder.encode(path);
    const dataBytes = content instanceof Uint8Array ? content : encoder.encode(String(content ?? ''));
    const crc = crc32(dataBytes);
    const size = dataBytes.length;

    // Local file header (30 bytes + filename)
    const localHeader = new Uint8Array(30 + nameBytes.length);
    const lv = new DataView(localHeader.buffer);
    lv.setUint32(0, 0x04034b50, true); // Local header signature
    lv.setUint16(4, 20, true); // Version needed
    lv.setUint16(6, 0x0800, true); // UTF-8 filename flag
    lv.setUint16(8, 0, true); // Compression: 0 (store)
    lv.setUint16(10, 0, true); // Mod time
    lv.setUint16(12, 0x5421, true); // Mod date
    lv.setUint32(14, crc, true);
    lv.setUint32(18, size, true);
    lv.setUint32(22, size, true);
    lv.setUint16(26, nameBytes.length, true);
    lv.setUint16(28, 0, true);
    localHeader.set(nameBytes, 30);

    // Central directory header (46 bytes + filename)
    const centralHeader = new Uint8Array(46 + nameBytes.length);
    const cv = new DataView(centralHeader.buffer);
    cv.setUint32(0, 0x02014b50, true);
    cv.setUint16(4, 20, true);
    cv.setUint16(6, 20, true);
    cv.setUint16(8, 0x0800, true);
    cv.setUint16(10, 0, true);
    cv.setUint16(12, 0, true);
    cv.setUint16(14, 0x5421, true);
    cv.setUint32(16, crc, true);
    cv.setUint32(20, size, true);
    cv.setUint32(24, size, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint16(30, 0, true);
    cv.setUint16(32, 0, true);
    cv.setUint16(34, 0, true);
    cv.setUint16(36, 0, true);
    cv.setUint32(38, 0, true);
    cv.setUint32(42, offset, true);
    centralHeader.set(nameBytes, 46);

    localParts.push(localHeader, dataBytes);
    centralParts.push(centralHeader);
    offset += localHeader.length + dataBytes.length;
  }

  let centralSize = 0;
  for (const cp of centralParts) centralSize += cp.length;

  const endRecord = new Uint8Array(22);
  const ev = new DataView(endRecord.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(4, 0, true);
  ev.setUint16(6, 0, true);
  ev.setUint16(8, entries.length, true);
  ev.setUint16(10, entries.length, true);
  ev.setUint32(12, centralSize, true);
  ev.setUint32(16, offset, true);
  ev.setUint16(20, 0, true);

  const totalLength = offset + centralSize + endRecord.length;
  const out = new Uint8Array(totalLength);
  let pos = 0;
  for (const part of localParts) {
    out.set(part, pos);
    pos += part.length;
  }
  for (const part of centralParts) {
    out.set(part, pos);
    pos += part.length;
  }
  out.set(endRecord, pos);
  return out;
}

export function buildZipBlob(entries) {
  return new Blob([buildZipBytes(entries)], { type: 'application/zip' });
}

export function buildPrBundleEntries({
  entry,
  files,
  branchName,
  bundledCatalogText,
  includeEn = Boolean(files?.questionsJson),
  includeEs = Boolean(files?.questionsEsJson),
  includeComments = Boolean(files?.commentsJson),
}) {
  const cleanBranch = sanitizeBranchName(branchName || entry.title || entry.id);
  const mergedWebCatalog = mergeCatalogJson(bundledCatalogText, entry, true, { includeEs, includeComments });
  const mergedAndroidCatalog = mergeCatalogJson(bundledCatalogText, entry, false, { includeEs, includeComments });

  const zipEntries = [];
  if (includeEn && files?.questionsJson) {
    zipEntries.push(
      { path: `docs/exams/${entry.id}/questions_en.json`, content: files.questionsJson },
      { path: `app/src/main/assets/exams/${entry.id}/questions_en.json`, content: files.questionsJson }
    );
  }
  if (includeEs && files?.questionsEsJson) {
    zipEntries.push(
      { path: `docs/exams/${entry.id}/questions_es.json`, content: files.questionsEsJson },
      { path: `app/src/main/assets/exams/${entry.id}/questions_es.json`, content: files.questionsEsJson }
    );
  }
  if (includeComments && files?.commentsJson) {
    zipEntries.push(
      { path: `docs/exams/${entry.id}/comments.json`, content: files.commentsJson },
      { path: `app/src/main/assets/exams/${entry.id}/comments.json`, content: files.commentsJson }
    );
  }

  zipEntries.push(
    { path: 'docs/exams/catalog.json', content: mergedWebCatalog },
    { path: 'app/src/main/assets/exams/catalog.json', content: mergedAndroidCatalog },
    {
      path: 'README_PR.md',
      content: [
        `# Paquete para Pull Request: ${entry.title} (${entry.shortCode || entry.id.toUpperCase()})`,
        '',
        `Rama sugerida: \`${cleanBranch}\` -> \`main\``,
        '',
        '```bash',
        `git checkout -b ${cleanBranch}`,
        '# Copia las carpetas docs/ y app/ de este ZIP en la raíz del repositorio',
        'git add docs/exams app/src/main/assets/exams',
        `git commit -m "feat(exam): actualizar ${entry.title}"`,
        `git push -u origin ${cleanBranch}`,
        '```',
        '',
      ].join('\n'),
    }
  );

  return zipEntries;
}

// --- GitHub REST & Git Data API Workflow ---

function utf8ToBase64(text) {
  const bytes = new TextEncoder().encode(String(text ?? ''));
  let binary = '';
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
  }
  return btoa(binary);
}

function base64ToUtf8(b64) {
  const binary = atob(String(b64 || '').replace(/\s+/g, ''));
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return new TextDecoder().decode(bytes);
}

async function githubRequest(method, endpoint, token, body = null) {
  const res = await fetch(`https://api.github.com${endpoint}`, {
    method,
    headers: {
      Accept: 'application/vnd.github+json',
      'X-GitHub-Api-Version': '2022-11-28',
      Authorization: `Bearer ${token}`,
      ...(body ? { 'Content-Type': 'application/json' } : {}),
    },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });

  const text = await res.text();
  let json = {};
  if (text) {
    try {
      json = JSON.parse(text);
    } catch {
      json = {};
    }
  }
  if (!res.ok) {
    throw new Error(json?.message || `Error HTTP ${res.status} en GitHub API`);
  }
  return json;
}

async function fetchRepoFileTextOrNull(fullSlug, path, ref, token) {
  try {
    const data = await githubRequest(
      'GET',
      `/repos/${fullSlug}/contents/${path}?ref=${encodeURIComponent(ref)}`,
      token
    );
    if (!data?.content) return null;
    return base64ToUtf8(data.content);
  } catch {
    return null;
  }
}

function encodeRefPath(branchName) {
  return String(branchName || '')
    .split('/')
    .map((seg) => encodeURIComponent(seg))
    .join('/');
}

async function resolveBaseBranch(fullSlug, preferred, repoDefault, token) {
  try {
    await githubRequest('GET', `/repos/${fullSlug}/branches/${encodeRefPath(preferred)}`, token);
    return preferred;
  } catch {
    return repoDefault || 'main';
  }
}

async function createBlob(fullSlug, text, token) {
  const obj = await githubRequest('POST', `/repos/${fullSlug}/git/blobs`, token, {
    content: utf8ToBase64(text),
    encoding: 'base64',
  });
  return obj.sha;
}

async function fetchMatchingBranchNames(fullSlug, desiredBranch, token) {
  const found = new Set();
  try {
    const refs = await githubRequest(
      'GET',
      `/repos/${fullSlug}/git/matching-refs/heads/${encodeRefPath(desiredBranch)}`,
      token
    );
    const list = Array.isArray(refs) ? refs : refs?.ref ? [refs] : [];
    for (const item of list) {
      const refStr = String(item?.ref || '');
      if (refStr.startsWith('refs/heads/')) {
        found.add(refStr.slice('refs/heads/'.length));
      }
    }
  } catch {
    // fallback to exact branch lookup below
  }
  return found;
}

async function doesExactBranchExist(fullSlug, candidate, token) {
  try {
    await githubRequest('GET', `/repos/${fullSlug}/branches/${encodeRefPath(candidate)}`, token);
    return true;
  } catch {
    return false;
  }
}

async function createUniqueBranchRef(pushRepoSlug, desiredBranch, commitSha, token, upstreamSlug = FIXED_TARGET_REPO_SLUG) {
  const existingSet = await fetchMatchingBranchNames(pushRepoSlug, desiredBranch, token);
  if (upstreamSlug && upstreamSlug !== pushRepoSlug) {
    const upstreamRefs = await fetchMatchingBranchNames(upstreamSlug, desiredBranch, token);
    for (const name of upstreamRefs) existingSet.add(name);
  }

  let candidate = resolveNextSequentialBranch(desiredBranch, existingSet);
  let attempt = 2;
  while (attempt <= 30) {
    const existsInPush = await doesExactBranchExist(pushRepoSlug, candidate, token);
    const existsInUpstream =
      !existsInPush && upstreamSlug && upstreamSlug !== pushRepoSlug
        ? await doesExactBranchExist(upstreamSlug, candidate, token)
        : false;
    if (!existsInPush && !existsInUpstream) {
      await githubRequest('POST', `/repos/${pushRepoSlug}/git/refs`, token, {
        ref: `refs/heads/${candidate}`,
        sha: commitSha,
      });
      return candidate;
    }
    existingSet.add(candidate);
    candidate = resolveNextSequentialBranch(desiredBranch, existingSet);
    attempt++;
  }

  const fallback = appendSequentialBranchSuffix(sanitizeBranchName(desiredBranch), Number(String(Date.now()).slice(-5)));
  await githubRequest('POST', `/repos/${pushRepoSlug}/git/refs`, token, {
    ref: `refs/heads/${fallback}`,
    sha: commitSha,
  });
  return fallback;
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export async function submitExamPullRequest({
  entry,
  files,
  branchNameInput,
  isCommentsOnly = false,
  isNewExam = false,
  includeEn = Boolean(files?.questionsJson),
  includeEs = Boolean(files?.questionsEsJson),
  includeComments = Boolean(files?.commentsJson),
  githubToken,
  targetBaseBranch = 'main',
  onStatus = () => {},
}) {
  const cleanToken = String(githubToken || '').trim();
  if (!cleanToken) {
    throw new Error('Introduce tu token personal de GitHub para crear la rama y abrir la PR.');
  }

  const effectiveEn = Boolean(includeEn && files?.questionsJson);
  const effectiveEs = Boolean(includeEs && files?.questionsEsJson);
  const effectiveComments = Boolean(includeComments && files?.commentsJson);
  if (!effectiveEn && !effectiveEs && !effectiveComments) {
    throw new Error('No hay archivos seleccionados para incluir en la Pull Request.');
  }

  const desiredBranch = branchNameInput
    ? sanitizeBranchName(branchNameInput)
    : isNewExam
      ? buildExamBranchName(entry.title || entry.id, { commentsOnly: false })
      : buildExamBranchName(entry.title || entry.id, {
          commentsOnly: isCommentsOnly,
          includeQuestionsEn: effectiveEn,
          includeQuestionsEs: effectiveEs,
          includeComments: effectiveComments,
        });

  onStatus('Verificando usuario y permisos de GitHub…');
  const userObj = await githubRequest('GET', '/user', cleanToken);
  const userLogin = String(userObj?.login || '').trim();
  if (!userLogin) throw new Error('No se pudo verificar el usuario autenticado en GitHub.');

  const repoObj = await githubRequest('GET', `/repos/${FIXED_TARGET_REPO_SLUG}`, cleanToken);
  const hasPushAccess = repoObj?.permissions?.push === true;
  const repoDefaultBranch = repoObj?.default_branch || 'main';
  const baseBranch = await resolveBaseBranch(
    FIXED_TARGET_REPO_SLUG,
    targetBaseBranch,
    repoDefaultBranch,
    cleanToken
  );

  const upstreamRef = await githubRequest(
    'GET',
    `/repos/${FIXED_TARGET_REPO_SLUG}/git/ref/heads/${encodeRefPath(baseBranch)}`,
    cleanToken
  );
  const baseCommitSha = upstreamRef.object.sha;
  const baseCommitObj = await githubRequest(
    'GET',
    `/repos/${FIXED_TARGET_REPO_SLUG}/git/commits/${baseCommitSha}`,
    cleanToken
  );
  const baseTreeSha = baseCommitObj.tree.sha;

  let pushRepoSlug = FIXED_TARGET_REPO_SLUG;
  let usedFork = false;
  let pushBaseCommitSha = baseCommitSha;
  let pushBaseTreeSha = baseTreeSha;

  if (!hasPushAccess) {
    usedFork = true;
    onStatus('Preparando fork automático para contribuir sin permisos de escritura…');
    const forkObj = await githubRequest('POST', `/repos/${FIXED_TARGET_REPO_SLUG}/forks`, cleanToken, {
      default_branch_only: true,
    });
    pushRepoSlug = forkObj?.full_name || `${userLogin}/${FIXED_TARGET_REPO_NAME}`;

    let forkReady = false;
    for (let attempt = 0; attempt < 10; attempt++) {
      try {
        const refAttempt = await githubRequest(
          'GET',
          `/repos/${pushRepoSlug}/git/ref/heads/${encodeRefPath(baseBranch)}`,
          cleanToken
        );
        const forkSha = refAttempt.object.sha;
        const forkCommit = await githubRequest('GET', `/repos/${pushRepoSlug}/git/commits/${forkSha}`, cleanToken);
        pushBaseCommitSha = forkSha;
        pushBaseTreeSha = forkCommit.tree.sha;
        forkReady = true;
        break;
      } catch {
        await sleep(1200);
      }
    }
    if (!forkReady) {
      throw new Error('Tu fork se está inicializando en GitHub. Espera unos segundos y vuelve a intentarlo.');
    }
  }

  onStatus('Actualizando catalog.json y subiendo archivos seleccionados…');
  const upstreamWebCatalog = await fetchRepoFileTextOrNull(
    FIXED_TARGET_REPO_SLUG,
    'docs/exams/catalog.json',
    baseBranch,
    cleanToken
  );
  const upstreamAndroidCatalog = await fetchRepoFileTextOrNull(
    FIXED_TARGET_REPO_SLUG,
    'app/src/main/assets/exams/catalog.json',
    baseBranch,
    cleanToken
  );

  const updatedWebCatalog = mergeCatalogJson(upstreamWebCatalog, entry, true, {
    includeEs: effectiveEs,
    includeComments: effectiveComments,
  });
  const updatedAndroidCatalog = mergeCatalogJson(upstreamAndroidCatalog, entry, false, {
    includeEs: effectiveEs,
    includeComments: effectiveComments,
  });

  const tree = [];
  if (effectiveEn) {
    const questionsBlobSha = await createBlob(pushRepoSlug, files.questionsJson, cleanToken);
    tree.push(
      { path: `docs/exams/${entry.id}/questions_en.json`, mode: '100644', type: 'blob', sha: questionsBlobSha },
      { path: `app/src/main/assets/exams/${entry.id}/questions_en.json`, mode: '100644', type: 'blob', sha: questionsBlobSha }
    );
  }
  if (effectiveEs) {
    const questionsEsBlobSha = await createBlob(pushRepoSlug, files.questionsEsJson, cleanToken);
    tree.push(
      { path: `docs/exams/${entry.id}/questions_es.json`, mode: '100644', type: 'blob', sha: questionsEsBlobSha },
      { path: `app/src/main/assets/exams/${entry.id}/questions_es.json`, mode: '100644', type: 'blob', sha: questionsEsBlobSha }
    );
  }
  if (effectiveComments) {
    const commentsBlobSha = await createBlob(pushRepoSlug, files.commentsJson, cleanToken);
    tree.push(
      { path: `docs/exams/${entry.id}/comments.json`, mode: '100644', type: 'blob', sha: commentsBlobSha },
      { path: `app/src/main/assets/exams/${entry.id}/comments.json`, mode: '100644', type: 'blob', sha: commentsBlobSha }
    );
  }

  if (upstreamWebCatalog !== updatedWebCatalog) {
    const webCatalogBlobSha = await createBlob(pushRepoSlug, updatedWebCatalog, cleanToken);
    tree.push({ path: 'docs/exams/catalog.json', mode: '100644', type: 'blob', sha: webCatalogBlobSha });
  }
  if (upstreamAndroidCatalog !== updatedAndroidCatalog) {
    const androidCatalogBlobSha = await createBlob(pushRepoSlug, updatedAndroidCatalog, cleanToken);
    tree.push({ path: 'app/src/main/assets/exams/catalog.json', mode: '100644', type: 'blob', sha: androidCatalogBlobSha });
  }

  const treeObj = await githubRequest('POST', `/repos/${pushRepoSlug}/git/trees`, cleanToken, {
    base_tree: pushBaseTreeSha,
    tree,
  });

  const partsLabel = [
    effectiveEn ? 'EN' : null,
    effectiveEs ? 'ES' : null,
    effectiveComments ? 'comentarios' : null,
  ].filter(Boolean).join(' + ');

  const shortCodeUpper = entry.shortCode || entry.id.toUpperCase();
  const commitMessage = isNewExam
    ? `feat(exam): añadir examen ${entry.title} (${shortCodeUpper})`
    : `feat(exam): actualizar ${partsLabel} en ${entry.title} (${shortCodeUpper})`;

  const commitObj = await githubRequest('POST', `/repos/${pushRepoSlug}/git/commits`, cleanToken, {
    message: commitMessage,
    tree: treeObj.sha,
    parents: [pushBaseCommitSha],
  });

  onStatus(`Comprobando ramas previas y creando '${desiredBranch}' hacia ${baseBranch}…`);
  const finalBranch = await createUniqueBranchRef(
    pushRepoSlug,
    desiredBranch,
    commitObj.sha,
    cleanToken,
    FIXED_TARGET_REPO_SLUG
  );
  const prHead = usedFork ? `${userLogin}:${finalBranch}` : finalBranch;

  const prTitle = isNewExam
    ? `Nuevo examen: ${entry.title} (${shortCodeUpper})`
    : `Actualización (${shortCodeUpper} · ${partsLabel}): ${entry.title}`;

  const prBody = [
    isNewExam
      ? '## Nuevo examen comunitario pendiente de validación'
      : '## Actualización comunitaria pendiente de validación',
    '',
    `- **ID:** \`${entry.id}\``,
    `- **Siglas:** \`${shortCodeUpper}\``,
    `- **Título:** ${entry.title}`,
    `- **Proveedor:** ${entry.provider || 'Comunidad'}`,
    `- **Rama:** \`${finalBranch}\` -> \`${baseBranch}\``,
    `- **Preguntas EN:** ${effectiveEn ? 'Actualizadas (`questions_en.json`)' : 'Sin cambios'}`,
    `- **Preguntas ES:** ${effectiveEs ? 'Actualizadas (`questions_es.json`)' : 'Sin cambios'}`,
    `- **Comentarios:** ${effectiveComments ? 'Actualizados (`comments.json`)' : 'Sin cambios'}`,
    '',
    'Al aprobar y hacer merge de esta PR en `main`, los cambios quedarán disponibles automáticamente para todos en GitHub Pages y en la próxima compilación de Android.',
  ].join('\n');

  const prObj = await githubRequest('POST', `/repos/${FIXED_TARGET_REPO_SLUG}/pulls`, cleanToken, {
    title: prTitle,
    head: prHead,
    base: baseBranch,
    body: prBody,
  });

  return {
    pullRequestUrl: prObj.html_url,
    pullRequestNumber: prObj.number,
    branchName: finalBranch,
    usedFork,
  };
}
