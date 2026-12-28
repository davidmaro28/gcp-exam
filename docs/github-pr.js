export const DEFAULT_REPO_HINT = 'davidmaro28/';

const REPO_REGEX = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;

export function parseRepoSlug(raw) {
  const cleaned = String(raw || '')
    .trim()
    .replace(/^https?:\/\/github\.com\//i, '')
    .replace(/\.git$/i, '')
    .replace(/^\/+|\/+$/g, '');
  if (!REPO_REGEX.test(cleaned)) {
    throw new Error(
      "Escribe el repositorio destino con formato 'usuario/repositorio' (ej. davidmaro28/mi-repo)."
    );
  }
  const [owner, repo] = cleaned.split('/', 2);
  return { owner, repo, fullSlug: `${owner}/${repo}` };
}

export function sanitizeBranchName(raw) {
  const normalized = String(raw || '')
    .trim()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[\s./]+/g, '-')
    .replace(/[^a-z0-9_-]+/g, '-')
    .replace(/-{2,}/g, '-')
    .replace(/^[-_]+|[-_]+$/g, '')
    .slice(0, 45);
  return normalized || 'nuevo-examen';
}

export function mergeCatalogJson(existingCatalogJson, entry, isWeb) {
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

  const prefix = isWeb ? `./exams/${entry.id}` : `exams/${entry.id}`;
  const hasEs = Boolean(entry.questionsEsPath || entry.secondaryLanguage);
  const hasComments = Boolean(entry.commentsPath || entry.hasCommentsFile || entry.hasImportedCommentsOverride);

  const newItem = {
    id: entry.id,
    shortCode: entry.shortCode || entry.id.toUpperCase(),
    title: entry.title,
    provider: entry.provider || 'Comunidad',
    description: entry.description || '',
    primaryLanguage: entry.primaryLanguage || 'EN',
    secondaryLanguage: hasEs ? entry.secondaryLanguage || 'ES' : null,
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

export function buildPrBundleEntries({ entry, files, branchName, bundledCatalogText }) {
  const cleanBranch = sanitizeBranchName(branchName || entry.title || entry.id);
  const mergedWebCatalog = mergeCatalogJson(bundledCatalogText, entry, true);
  const mergedAndroidCatalog = mergeCatalogJson(bundledCatalogText, entry, false);

  const zipEntries = [
    { path: `docs/exams/${entry.id}/questions_en.json`, content: files.questionsJson },
    { path: `app/src/main/assets/exams/${entry.id}/questions_en.json`, content: files.questionsJson },
  ];

  if (files.questionsEsJson) {
    zipEntries.push(
      { path: `docs/exams/${entry.id}/questions_es.json`, content: files.questionsEsJson },
      { path: `app/src/main/assets/exams/${entry.id}/questions_es.json`, content: files.questionsEsJson }
    );
  }
  if (files.commentsJson) {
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
        `git commit -m "feat(exam): añadir examen ${entry.title}"`,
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

async function resolveBaseBranch(fullSlug, preferred, repoDefault, token) {
  try {
    await githubRequest('GET', `/repos/${fullSlug}/git/ref/heads/${encodeURIComponent(preferred)}`, token);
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

async function createUniqueBranchRef(fullSlug, desiredBranch, commitSha, token) {
  let candidate = desiredBranch;
  for (let attempt = 1; attempt <= 6; attempt++) {
    let exists = false;
    try {
      await githubRequest('GET', `/repos/${fullSlug}/git/ref/heads/${encodeURIComponent(candidate)}`, token);
      exists = true;
    } catch {
      exists = false;
    }
    if (!exists) {
      await githubRequest('POST', `/repos/${fullSlug}/git/refs`, token, {
        ref: `refs/heads/${candidate}`,
        sha: commitSha,
      });
      return candidate;
    }
    candidate = `${desiredBranch.slice(0, 36)}-${attempt + 1}`;
  }

  const fallback = `${desiredBranch.slice(0, 30)}-${String(Date.now()).slice(-5)}`;
  await githubRequest('POST', `/repos/${fullSlug}/git/refs`, token, {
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
  repoSlugInput,
  branchNameInput,
  githubToken,
  targetBaseBranch = 'main',
  onStatus = () => {},
}) {
  const cleanRepo = parseRepoSlug(repoSlugInput);
  const cleanToken = String(githubToken || '').trim();
  if (!cleanToken) {
    throw new Error('Introduce tu token personal de GitHub para crear la rama y abrir la PR.');
  }

  const desiredBranch = sanitizeBranchName(branchNameInput || entry.title || entry.id);

  onStatus('Verificando usuario y permisos del repositorio…');
  const userObj = await githubRequest('GET', '/user', cleanToken);
  const userLogin = String(userObj?.login || '').trim();
  if (!userLogin) throw new Error('No se pudo verificar el usuario autenticado en GitHub.');

  const repoObj = await githubRequest('GET', `/repos/${cleanRepo.fullSlug}`, cleanToken);
  const hasPushAccess = repoObj?.permissions?.push === true;
  const baseBranch = await resolveBaseBranch(
    cleanRepo.fullSlug,
    targetBaseBranch,
    repoObj?.default_branch || 'main',
    cleanToken
  );

  const upstreamRef = await githubRequest(
    'GET',
    `/repos/${cleanRepo.fullSlug}/git/ref/heads/${encodeURIComponent(baseBranch)}`,
    cleanToken
  );
  const baseCommitSha = upstreamRef.object.sha;
  const baseCommitObj = await githubRequest(
    'GET',
    `/repos/${cleanRepo.fullSlug}/git/commits/${baseCommitSha}`,
    cleanToken
  );
  const baseTreeSha = baseCommitObj.tree.sha;

  let pushRepoSlug = cleanRepo.fullSlug;
  let usedFork = false;
  let pushBaseCommitSha = baseCommitSha;
  let pushBaseTreeSha = baseTreeSha;

  if (!hasPushAccess) {
    usedFork = true;
    onStatus('Preparando fork automático para contribuir sin permisos de escritura…');
    const forkObj = await githubRequest('POST', `/repos/${cleanRepo.fullSlug}/forks`, cleanToken, {
      default_branch_only: true,
    });
    pushRepoSlug = forkObj?.full_name || `${userLogin}/${cleanRepo.repo}`;

    let forkReady = false;
    for (let attempt = 0; attempt < 10; attempt++) {
      try {
        const refAttempt = await githubRequest(
          'GET',
          `/repos/${pushRepoSlug}/git/ref/heads/${encodeURIComponent(baseBranch)}`,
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

  onStatus('Actualizando catalog.json y subiendo archivos del examen…');
  const upstreamWebCatalog = await fetchRepoFileTextOrNull(
    cleanRepo.fullSlug,
    'docs/exams/catalog.json',
    baseBranch,
    cleanToken
  );
  const upstreamAndroidCatalog = await fetchRepoFileTextOrNull(
    cleanRepo.fullSlug,
    'app/src/main/assets/exams/catalog.json',
    baseBranch,
    cleanToken
  );

  const updatedWebCatalog = mergeCatalogJson(upstreamWebCatalog, entry, true);
  const updatedAndroidCatalog = mergeCatalogJson(upstreamAndroidCatalog, entry, false);

  const questionsBlobSha = await createBlob(pushRepoSlug, files.questionsJson, cleanToken);
  const questionsEsBlobSha = files.questionsEsJson
    ? await createBlob(pushRepoSlug, files.questionsEsJson, cleanToken)
    : null;
  const commentsBlobSha = files.commentsJson
    ? await createBlob(pushRepoSlug, files.commentsJson, cleanToken)
    : null;
  const webCatalogBlobSha = await createBlob(pushRepoSlug, updatedWebCatalog, cleanToken);
  const androidCatalogBlobSha = await createBlob(pushRepoSlug, updatedAndroidCatalog, cleanToken);

  const tree = [
    { path: `docs/exams/${entry.id}/questions_en.json`, mode: '100644', type: 'blob', sha: questionsBlobSha },
    {
      path: `app/src/main/assets/exams/${entry.id}/questions_en.json`,
      mode: '100644',
      type: 'blob',
      sha: questionsBlobSha,
    },
  ];
  if (questionsEsBlobSha) {
    tree.push(
      { path: `docs/exams/${entry.id}/questions_es.json`, mode: '100644', type: 'blob', sha: questionsEsBlobSha },
      {
        path: `app/src/main/assets/exams/${entry.id}/questions_es.json`,
        mode: '100644',
        type: 'blob',
        sha: questionsEsBlobSha,
      }
    );
  }
  if (commentsBlobSha) {
    tree.push(
      { path: `docs/exams/${entry.id}/comments.json`, mode: '100644', type: 'blob', sha: commentsBlobSha },
      {
        path: `app/src/main/assets/exams/${entry.id}/comments.json`,
        mode: '100644',
        type: 'blob',
        sha: commentsBlobSha,
      }
    );
  }
  tree.push(
    { path: 'docs/exams/catalog.json', mode: '100644', type: 'blob', sha: webCatalogBlobSha },
    { path: 'app/src/main/assets/exams/catalog.json', mode: '100644', type: 'blob', sha: androidCatalogBlobSha }
  );

  const treeObj = await githubRequest('POST', `/repos/${pushRepoSlug}/git/trees`, cleanToken, {
    base_tree: pushBaseTreeSha,
    tree,
  });

  const commitObj = await githubRequest('POST', `/repos/${pushRepoSlug}/git/commits`, cleanToken, {
    message: `feat(exam): añadir examen ${entry.title} (${entry.shortCode || entry.id.toUpperCase()})`,
    tree: treeObj.sha,
    parents: [pushBaseCommitSha],
  });

  onStatus(`Creando rama '${desiredBranch}' y abriendo Pull Request hacia ${baseBranch}…`);
  const finalBranch = await createUniqueBranchRef(pushRepoSlug, desiredBranch, commitObj.sha, cleanToken);
  const prHead = usedFork ? `${userLogin}:${finalBranch}` : finalBranch;

  const prBody = [
    '## Nuevo examen comunitario pendiente de validación',
    '',
    `- **ID:** \`${entry.id}\``,
    `- **Siglas:** \`${entry.shortCode || entry.id.toUpperCase()}\``,
    `- **Título:** ${entry.title}`,
    `- **Proveedor:** ${entry.provider || 'Comunidad'}`,
    `- **Rama:** \`${finalBranch}\` -> \`${baseBranch}\``,
    `- **Traducción ES:** ${files.questionsEsJson ? 'Sí (`questions_es.json`)' : 'No'}`,
    `- **Comentarios:** ${files.commentsJson ? 'Sí (`comments.json`)' : 'No'}`,
    '',
    'Al aprobar y hacer merge de esta PR en `main`, el examen quedará disponible automáticamente para todos en GitHub Pages y en la próxima compilación de Android.',
  ].join('\n');

  const prObj = await githubRequest('POST', `/repos/${cleanRepo.fullSlug}/pulls`, cleanToken, {
    title: `Nuevo examen: ${entry.title} (${entry.shortCode || entry.id.toUpperCase()})`,
    head: prHead,
    base: baseBranch,
    body: prBody,
  });

  return {
    pullRequestUrl: prObj.html_url,
    pullRequestNumber: prObj.number,
    branchName: finalBranch,
    targetRepo: cleanRepo.fullSlug,
    usedFork,
  };
}
