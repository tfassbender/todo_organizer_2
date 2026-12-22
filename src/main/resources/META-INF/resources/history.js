// The history of a file (older versions in place of the editor) and the trash of a workspace.

// --- dates ---

// "Today, 09:12", "Yesterday, 18:40", "3 Dec, 14:02", "3 Dec 2025, 14:02"
function formatDate(iso) {
  const date = new Date(iso);
  const time = date.toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' });
  const today = new Date();
  const yesterday = new Date();
  yesterday.setDate(today.getDate() - 1);
  if (date.toDateString() === today.toDateString()) return `Today, ${time}`;
  if (date.toDateString() === yesterday.toDateString()) return `Yesterday, ${time}`;
  const year = date.getFullYear() === today.getFullYear() ? undefined : 'numeric';
  return `${date.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year })}, ${time}`;
}

// --- changes between two texts ---

// Compares line by line (longest common subsequence). Returns [{ type: 'same' | 'added' | 'removed', text }]
// in reading order; removed lines come before the added ones that replace them. Same as LineDiff in the Android app.
function diffLines(oldText, newText) {
  const a = oldText.split('\n');
  const b = newText.split('\n');
  let start = 0;
  while (start < a.length && start < b.length && a[start] === b[start]) start++;
  let endA = a.length, endB = b.length;
  while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) { endA--; endB--; }

  // only the part in the middle needs the table
  const rows = endA - start, cols = endB - start;
  const common = Array.from({ length: rows + 1 }, () => new Uint32Array(cols + 1));
  for (let i = rows - 1; i >= 0; i--) {
    for (let j = cols - 1; j >= 0; j--) {
      common[i][j] = a[start + i] === b[start + j] ? common[i + 1][j + 1] + 1 : Math.max(common[i + 1][j], common[i][j + 1]);
    }
  }

  const result = a.slice(0, start).map(text => ({ type: 'same', text }));
  let i = 0, j = 0;
  while (i < rows || j < cols) {
    if (i < rows && j < cols && a[start + i] === b[start + j]) {
      result.push({ type: 'same', text: a[start + i] });
      i++;
      j++;
    } else if (i < rows && (j === cols || common[i + 1][j] >= common[i][j + 1])) {
      result.push({ type: 'removed', text: a[start + i++] });
    } else {
      result.push({ type: 'added', text: b[start + j++] });
    }
  }
  return result.concat(a.slice(endA).map(text => ({ type: 'same', text })));
}

// --- history of a file ---

// While it is open, #history-wrapper with its own read-only editor takes the place of the real one. The real editor
// keeps its text, so nothing in here can be saved by accident.
let historyState = null;   // { workspaceId, filename, versions (newest first), index, contents: id -> text }
let historyEditor = null;

async function showHistory(workspaceId, filename) {
  await selectFile(workspaceId, filename);
  if (!isCurrentFile(workspaceId, filename)) return; // loading it failed
  closeMobileDrawer();
  await flushSaves();
  if (hasUnsavedChanges) return; // saving failed, there is a message already

  try {
    const versions = await fetch(`${todoUrl(workspaceId, filename)}/history`).then(parseJsonResponse);
    if (!isCurrentFile(workspaceId, filename)) return;
    if (versions.length === 0) {
      showConfirmModal({
        title: 'No earlier versions yet', confirm: 'OK', cancel: false,
        message: `A version of "${filename}" is kept whenever someone goes on editing it after a break of 10 minutes, or when another person edits it.`
      });
      return;
    }
    historyState = { workspaceId, filename, versions, index: 0, contents: {} };
    document.body.classList.add('history-open');
    document.getElementById('history-bar').classList.remove('hidden');
    document.getElementById('history-wrapper').classList.remove('hidden');
    document.getElementById('editor-wrapper').classList.add('hidden');
    document.getElementById('history-restore').classList.toggle('hidden', !canEdit(findWorkspace(workspaceId)));
    if (!historyEditor) {
      historyEditor = CodeMirror(document.getElementById('history-wrapper'), {
        theme: 'todo', mode: 'markdown', lineNumbers: true, lineWrapping: true, readOnly: true
      });
    }
    showVersion(0);
  } catch (err) {
    showErrorModal('Failed to load the history: ' + err.message);
  }
}

function closeHistory() {
  if (!historyState) return;
  historyState = null;
  document.body.classList.remove('history-open');
  document.getElementById('history-bar').classList.add('hidden');
  document.getElementById('history-wrapper').classList.add('hidden');
  document.getElementById('editor-wrapper').classList.remove('hidden');
  editor.refresh();
}

function versionLabel(version) {
  return formatDate(version.savedAt) + (version.author ? ` · ${version.author}` : '');
}

async function showVersion(index) {
  const state = historyState;
  state.index = index;
  const version = state.versions[index];
  document.getElementById('history-version').textContent = versionLabel(version);
  document.getElementById('history-older').disabled = index === state.versions.length - 1;
  document.getElementById('history-newer').disabled = index === 0;

  try {
    if (state.contents[version.id] === undefined) {
      const url = `${todoUrl(state.workspaceId, state.filename)}/history/${encodeURIComponent(version.id)}`;
      state.contents[version.id] = (await fetch(url).then(parseJsonResponse)).content;
    }
    // closed, or already at another version
    if (historyState !== state || state.index !== index) return;
    renderVersion(state.contents[version.id]);
  } catch (err) {
    showErrorModal('Failed to load the version: ' + err.message);
  }
}

function renderVersion(content) {
  const showChanges = document.getElementById('history-changes').checked;
  const lines = showChanges ? diffLines(content, editor.getValue()) : content.split('\n').map(text => ({ type: 'same', text }));
  const signs = { same: '', added: '+', removed: '−' };

  historyEditor.setValue(lines.map(line => line.text).join('\n'));
  // with the changes, the lines are those of two versions - then signs tell more than numbers
  historyEditor.setOption('lineNumberFormatter', n => showChanges ? signs[lines[n - 1]?.type] || '' : String(n));
  addHighlighting(historyEditor);
  lines.forEach((line, i) => {
    if (line.type !== 'same') historyEditor.addLineClass(i, 'background', `line-${line.type}`);
  });

  const legend = document.getElementById('history-legend');
  const changed = lines.some(line => line.type !== 'same');
  legend.innerHTML = !showChanges ? '' : changed
    ? '<span class="removed">− removed since then</span> <span class="added">+ added since then</span>'
    : 'Same as the current text';
  historyEditor.refresh();
  // start at the first change
  const first = lines.findIndex(line => line.type !== 'same');
  historyEditor.scrollTo(0, 0);
  if (first > 0) historyEditor.scrollIntoView({ line: first, ch: 0 }, 80);
}

async function restoreVersion() {
  const { workspaceId, filename, versions, index } = historyState;
  if (!await showConfirmModal({
    title: 'Restore this version?', confirm: 'Restore',
    message: `The text of "${filename}" is replaced with the version "${versionLabel(versions[index])}". The current text stays in the history.`
  })) return;
  const button = document.getElementById('history-restore');
  button.disabled = true;
  try {
    await flushSaves();
    const url = `${todoUrl(workspaceId, filename)}/history/${encodeURIComponent(versions[index].id)}/restore`;
    const dto = await fetch(url, { method: 'POST' }).then(parseJsonResponse);
    updateCachedFile(workspaceId, dto);
    updateFileIcon(workspaceId, dto);
    if (isCurrentFile(workspaceId, filename)) {
      closeHistory();
      currentFile.content = dto.content;
      currentFile.version = dto.version;
      replaceEditorContentKeepingPosition(dto.content);
      setUnsavedChanges(false);
    }
    showToast('The version was restored. The previous text is in the history.');
  } catch (err) {
    showErrorModal('Failed to restore the version: ' + err.message);
  } finally {
    button.disabled = false;
  }
}

function openVersionMenu(anchor) {
  openMenu(historyState.versions.map((version, i) => ({
    label: versionLabel(version), icon: i === historyState.index ? 'fa-check' : '', show: true, action: () => showVersion(i)
  })), anchor);
}

// --- trash of a workspace ---

let trashState = null; // { workspaceId, preview: the deleted file whose content is shown, or null }

function showTrash(workspaceId) {
  trashState = { workspaceId, preview: null };
  const ws = findWorkspace(workspaceId);
  document.getElementById('trash-title').textContent = `Trash of ${ws.personal ? 'your personal workspace' : `"${ws.name}"`}`;
  document.getElementById('trash-list').innerHTML = '';
  document.getElementById('trash-hint').textContent = '';
  document.getElementById('trash-overlay').classList.remove('hidden');
  return loadTrash();
}

async function loadTrash() {
  const state = trashState;
  showTrashPreview(null);
  document.getElementById('trash-error').textContent = '';
  try {
    const trash = await fetch(`${workspaceUrl(state.workspaceId)}/trash`).then(parseJsonResponse);
    if (trashState !== state) return;
    const list = document.getElementById('trash-list');
    list.innerHTML = '';
    trash.files.forEach(file => list.appendChild(createTrashItem(file)));
    document.getElementById('trash-hint').textContent = trash.files.length === 0
      ? 'The trash is empty.'
      : `Files are removed for good after ${trash.keepDays} days.`;
  } catch (err) {
    document.getElementById('trash-error').textContent = err.message;
  }
}

function createTrashItem(file) {
  const row = document.createElement('div');
  row.className = 'trash-item';

  const open = document.createElement('button');
  open.className = 'trash-file';
  open.title = 'Show the content';
  const name = document.createElement('span');
  name.className = 'file-name';
  name.textContent = file.filename;
  const info = document.createElement('span');
  info.className = 'trash-info';
  info.textContent = `Deleted: ${formatDate(file.deletedAt)}${file.deletedBy ? ` by ${file.deletedBy}` : ''}`;
  open.append(name, info);
  open.addEventListener('click', () => openTrashedFile(file));
  row.appendChild(open);

  if (canEdit(findWorkspace(trashState.workspaceId))) {
    const restore = document.createElement('button');
    restore.textContent = 'Restore';
    restore.addEventListener('click', () => restoreFromTrash(file));
    row.appendChild(restore);
  }
  return row;
}

async function openTrashedFile(file) {
  try {
    showTrashPreview(await fetch(trashUrl(trashState.workspaceId, file.id)).then(parseJsonResponse));
  } catch (err) {
    document.getElementById('trash-error').textContent = err.message;
  }
}

// file: null goes back to the list
function showTrashPreview(file) {
  trashState.preview = file;
  const preview = document.getElementById('trash-preview');
  preview.innerHTML = '';
  if (file) {
    const title = document.createElement('h3');
    title.textContent = file.filename;
    const text = document.createElement('div');
    text.className = 'trash-text';
    file.content.split('\n').forEach(line => {
      const el = document.createElement('div');
      el.className = lineClass(line) || '';
      el.textContent = line || '\u00a0';
      text.appendChild(el);
    });
    preview.append(title, text);
  }
  preview.classList.toggle('hidden', !file);
  document.getElementById('trash-list').classList.toggle('hidden', !!file);
  document.getElementById('trash-hint').classList.toggle('hidden', !!file);
  document.getElementById('trash-back').classList.toggle('hidden', !file);
  document.getElementById('trash-restore').classList.toggle('hidden', !file || !canEdit(findWorkspace(trashState.workspaceId)));
}

function trashUrl(workspaceId, id) {
  return `${workspaceUrl(workspaceId)}/trash/${encodeURIComponent(id)}`;
}

async function restoreFromTrash(file) {
  try {
    const dto = await fetch(`${trashUrl(trashState.workspaceId, file.id)}/restore`, { method: 'POST' }).then(parseJsonResponse);
    await loadWorkspaces();
    await loadTrash();
    const { workspaceId } = trashState;
    showToast(dto.filename === file.filename ? `"${dto.filename}" was restored.` : `Restored as "${dto.filename}", because the name is taken.`, {
      label: 'Open',
      run: () => {
        document.getElementById('trash-overlay').classList.add('hidden');
        closeMobileDrawer();
        selectFile(workspaceId, dto.filename);
      }
    });
  } catch (err) {
    document.getElementById('trash-error').textContent = err.message;
  }
}

// "Undo" right after deleting
async function undoDelete(workspaceId, trashId) {
  try {
    const dto = await fetch(`${trashUrl(workspaceId, trashId)}/restore`, { method: 'POST' }).then(parseJsonResponse);
    await loadWorkspaces();
    selectFile(workspaceId, dto.filename);
  } catch (err) {
    showErrorModal('Failed to restore the file: ' + err.message);
  }
}

// --- wiring ---

document.addEventListener('DOMContentLoaded', () => {
  document.getElementById('history-older').addEventListener('click', () => showVersion(historyState.index + 1));
  document.getElementById('history-newer').addEventListener('click', () => showVersion(historyState.index - 1));
  document.getElementById('history-version').addEventListener('click', event => {
    event.stopPropagation();
    openVersionMenu(event.currentTarget);
  });
  document.getElementById('history-changes').addEventListener('change', () => showVersion(historyState.index));
  document.getElementById('history-restore').addEventListener('click', restoreVersion);
  document.getElementById('history-close').addEventListener('click', closeHistory);

  document.getElementById('trash-back').addEventListener('click', () => showTrashPreview(null));
  document.getElementById('trash-restore').addEventListener('click', () => restoreFromTrash(trashState.preview));
  document.getElementById('trash-close').addEventListener('click', () => {
    document.getElementById('trash-overlay').classList.add('hidden');
  });
});
