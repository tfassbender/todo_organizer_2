// State of the workspaces and files, the sidebar, loading and saving.
// A file is identified by its workspace id plus filename.

let authMode = 'none';
let currentUser = null;

let workspaces = [];          // [{id, name, personal, role, members, hidden}] - personal first
let filesByWorkspace = {};    // workspace id -> [{filename, content, icon, version, hidden}] in the user's order
let currentFile = null;       // {workspaceId, filename, content, version, icon}
let showHidden = false;       // "Edit visibility" mode: list everything, with a visibility checkbox each

// Saves run one after another, so each PUT carries the version returned by the previous one.
// Loading a file also waits for it, so it never reads a state older than the last save.
let pendingSaves = Promise.resolve();

// True while the editor holds changes the server doesn't have yet (pending or failed save).
// Then a reload must not replace the editor content, and an expired session must not redirect.
let hasUnsavedChanges = false;

// --- helpers ---

function workspaceUrl(workspaceId) {
  return `/api/v1/workspaces/${encodeURIComponent(workspaceId)}`;
}

function todoUrl(workspaceId, filename) {
  return `${workspaceUrl(workspaceId)}/todos/${encodeURIComponent(filename)}`;
}

function findWorkspace(workspaceId) {
  return workspaces.find(ws => ws.id === workspaceId);
}

function workspaceLabel(workspace) {
  return workspace.personal ? 'Personal workspace' : workspace.name;
}

function canEdit(workspace) {
  return workspace && (workspace.role === 'owner' || workspace.role === 'editor');
}

function findCachedFile(workspaceId, filename) {
  return (filesByWorkspace[workspaceId] || []).find(f => f.filename === filename);
}

function isCurrentFile(workspaceId, filename) {
  return currentFile && currentFile.workspaceId === workspaceId && currentFile.filename === filename;
}

function fileItemSelector(workspaceId, filename) {
  return `.file-item[data-workspace="${CSS.escape(workspaceId)}"][data-filename="${CSS.escape(filename)}"]`;
}

function setUnsavedChanges(unsaved) {
  hasUnsavedChanges = unsaved;
  showSaveStatus(unsaved ? 'saving' : 'saved');
}

// status: saving, saved or failed
function showSaveStatus(status) {
  const el = document.getElementById('save-status');
  const visible = currentFile || status === 'failed';
  el.textContent = visible ? { saving: 'Saving…', saved: 'Saved', failed: 'Not saved' }[status] : '';
  el.className = status;
}

// The name and the workspace of the open file, above the editor
function renderFileHeader() {
  const workspace = currentFile && findWorkspace(currentFile.workspaceId);
  document.getElementById('file-header-name').textContent = currentFile ? currentFile.filename : 'No file open';
  document.getElementById('file-header-workspace').textContent = workspace ? workspaceLabel(workspace) : '';
  document.getElementById('file-header-menu').classList.toggle('hidden', !currentFile);
  document.title = currentFile ? `${currentFile.filename} - TODO` : 'TODO';
}

// The state of a file, computed by the backend: important > question > todo > done
const FILE_ICONS = {
  'icon_important_small.png': 'fas fa-circle-exclamation important',
  'icon_question_small.png': 'far fa-circle-question question',
  'icon_todo_small.png': 'far fa-circle todo',
  'icon_done_small.png': 'far fa-circle-check done'
};

// Hidden files come without an icon
function setFileIcon(element, icon) {
  element.className = `file-icon ${FILE_ICONS[icon] || 'far fa-circle unknown'}`;
}

// Files the user sees in the sidebar (not hidden, workspace not hidden) - the search works on these
function visibleFiles() {
  const result = [];
  workspaces.filter(ws => !ws.hidden).forEach(ws => {
    (filesByWorkspace[ws.id] || []).filter(f => !f.hidden).forEach(f => result.push({ workspace: ws, file: f }));
  });
  return result;
}

// --- loading ---

// Loads all workspaces with their file lists and redraws the sidebar.
// Hidden workspaces and hidden files are listed without content.
async function loadWorkspaces(selectFirst = false) {
  try {
    workspaces = await fetch('/api/v1/workspaces').then(parseJsonResponse);
    const lists = await Promise.all(workspaces.map(ws => {
      const url = `${workspaceUrl(ws.id)}/todos${ws.hidden ? '?no-content' : ''}`;
      return fetch(url).then(parseJsonResponse);
    }));

    filesByWorkspace = {};
    workspaces.forEach((ws, i) => filesByWorkspace[ws.id] = lists[i]);
    renderSidebar();

    if (currentFile && !findCachedFile(currentFile.workspaceId, currentFile.filename)) {
      // the current file was moved or deleted by someone else
      showErrorModal(`"${currentFile.filename}" was moved or deleted in the meantime.`);
      clearEditor();
    }

    if (selectFirst && !currentFile) {
      const last = lastFile();
      const first = visibleFiles()[0];
      if (last && findCachedFile(last.workspaceId, last.filename)) {
        selectFile(last.workspaceId, last.filename);
      } else if (first) {
        selectFile(first.workspace.id, first.file.filename);
      }
    }
  } catch (err) {
    console.warn("Error loading the workspaces:", err);
    showErrorModal("Failed to load the file list: " + err.message);
  }
}

// The file to open again after a reload or on the next visit, per user. The tab's own file comes first
// (sessionStorage survives F5), so a reload doesn't switch to the file of another tab.
function lastFileKey() {
  return `lastFile:${currentUser ? currentUser.id : ''}`;
}

function rememberLastFile() {
  const value = JSON.stringify({ workspaceId: currentFile.workspaceId, filename: currentFile.filename });
  sessionStorage.setItem(lastFileKey(), value);
  localStorage.setItem(lastFileKey(), value);
}

function lastFile() {
  try {
    return JSON.parse(sessionStorage.getItem(lastFileKey()) || localStorage.getItem(lastFileKey()));
  } catch {
    return null;
  }
}

// --- sidebar ---

function renderSidebar() {
  const fileList = document.getElementById('file-list');
  fileList.innerHTML = '';
  const collapsed = collapsedWorkspaces();

  workspaces.forEach(ws => {
    if (ws.hidden && !showHidden) return;

    const group = document.createElement('div');
    group.className = 'workspace-group';
    group.dataset.workspace = ws.id;
    const isCollapsed = collapsed.includes(ws.id);
    group.appendChild(createWorkspaceHeader(ws, isCollapsed));

    const list = document.createElement('div');
    list.className = 'workspace-files';
    list.dataset.workspace = ws.id;
    if (isCollapsed) {
      list.classList.add('hidden');
    }

    (filesByWorkspace[ws.id] || [])
      .filter(file => showHidden || !file.hidden)
      .forEach(file => list.appendChild(createFileItem(ws, file)));

    if (list.children.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'workspace-empty';
      empty.textContent = showHidden || (filesByWorkspace[ws.id] || []).length === 0 ? 'No files yet' : 'All files hidden';
      list.appendChild(empty);
    }

    group.appendChild(list);
    fileList.appendChild(group);
    if (!showHidden) {
      initializeDragAndDrop(list, ws.id);
    }
  });

  markSelectedFile();
}

function createWorkspaceHeader(ws, isCollapsed) {
  const header = document.createElement('div');
  header.className = 'workspace-header';

  if (showHidden && !ws.personal) {
    header.appendChild(createVisibilityCheckbox(!ws.hidden, `Show the workspace "${ws.name}"`,
      checked => setWorkspaceHidden(ws, !checked)));
  }

  const caret = document.createElement('i');
  caret.className = `fas ${isCollapsed ? 'fa-caret-right' : 'fa-caret-down'} workspace-caret`;
  header.appendChild(caret);

  const name = document.createElement('span');
  name.className = 'workspace-name';
  name.textContent = workspaceLabel(ws);
  header.appendChild(name);

  if (ws.role === 'viewer') {
    const viewer = document.createElement('i');
    viewer.className = 'fas fa-eye workspace-badge';
    viewer.title = 'You can only view this workspace';
    header.appendChild(viewer);
  }

  const menuButton = document.createElement('button');
  menuButton.className = 'ghost';
  menuButton.title = `Menu of "${workspaceLabel(ws)}"`;
  menuButton.innerHTML = '<i class="fas fa-ellipsis-vertical"></i>';
  menuButton.addEventListener('click', event => {
    event.stopPropagation();
    openWorkspaceMenu(ws.id, menuButton);
  });
  header.appendChild(menuButton);

  header.addEventListener('contextmenu', event => {
    event.preventDefault();
    openWorkspaceMenu(ws.id, header, event.clientX, event.clientY);
  });
  header.addEventListener('click', () => toggleWorkspaceCollapsed(ws.id));
  return header;
}

function createFileItem(ws, file) {
  const item = document.createElement('div');
  item.className = 'file-item';
  if (file.hidden) item.classList.add('is-hidden');
  item.dataset.workspace = ws.id;
  item.dataset.filename = file.filename;

  if (showHidden) {
    const checkbox = createVisibilityCheckbox(!file.hidden, `Show "${file.filename}"`,
      checked => setFileHidden(ws.id, file.filename, !checked));
    if (ws.hidden) {
      checkbox.disabled = true;
      checkbox.title = 'The whole workspace is hidden';
    }
    item.appendChild(checkbox);
  }

  const icon = document.createElement('i');
  setFileIcon(icon, file.icon);
  item.appendChild(icon);

  const text = document.createElement('span');
  text.className = 'file-name';
  text.textContent = file.filename;
  item.appendChild(text);

  const menuButton = document.createElement('button');
  menuButton.className = 'ghost file-menu-button';
  menuButton.title = 'File actions';
  menuButton.innerHTML = '<i class="fas fa-ellipsis-vertical"></i>';
  menuButton.addEventListener('click', event => {
    event.stopPropagation();
    openFileMenu(ws.id, file.filename, menuButton);
  });
  item.appendChild(menuButton);

  item.addEventListener('click', () => {
    selectFile(ws.id, file.filename);
    closeMobileDrawer();
  });
  item.addEventListener('contextmenu', event => {
    event.preventDefault();
    openFileMenu(ws.id, file.filename, item, event.clientX, event.clientY);
  });
  return item;
}

function createVisibilityCheckbox(checked, title, onChange) {
  const checkbox = document.createElement('input');
  checkbox.type = 'checkbox';
  checkbox.className = 'visibility-checkbox';
  checkbox.checked = checked;
  checkbox.title = title;
  checkbox.addEventListener('click', event => event.stopPropagation());
  checkbox.addEventListener('change', () => onChange(checkbox.checked));
  return checkbox;
}

function markSelectedFile() {
  renderFileHeader();
  if (currentFile) rememberLastFile();
  document.querySelectorAll('.file-item').forEach(el => el.classList.remove('selected'));
  if (currentFile) {
    document.querySelector(fileItemSelector(currentFile.workspaceId, currentFile.filename))?.classList.add('selected');
  }
}

function collapsedWorkspaces() {
  try {
    return JSON.parse(localStorage.getItem('collapsedWorkspaces')) || [];
  } catch {
    return [];
  }
}

function toggleWorkspaceCollapsed(workspaceId) {
  const collapsed = collapsedWorkspaces();
  const index = collapsed.indexOf(workspaceId);
  if (index >= 0) collapsed.splice(index, 1); else collapsed.push(workspaceId);
  localStorage.setItem('collapsedWorkspaces', JSON.stringify(collapsed));
  renderSidebar();
}

function toggleShowHidden() {
  showHidden = !showHidden;
  const button = document.getElementById('show-hidden-button');
  button.classList.toggle('active', showHidden);
  button.innerHTML = showHidden
    ? '<i class="fas fa-eye-slash"></i> Done'
    : '<i class="fas fa-eye"></i> Edit visibility';
  // hidden workspaces were loaded without content - load it now that they may become visible
  loadWorkspaces();
}

// Drag-and-drop reorders files within one workspace group only. Moving between workspaces goes
// through "Move to...", so files are never shared by accident.
function initializeDragAndDrop(list, workspaceId) {
  new Sortable(list, {
    animation: 150,
    ghostClass: 'drag-ghost',
    filter: '.workspace-empty',
    // Without a delay every attempt to scroll the file list on a touch screen
    // starts a drag instead. Long press to reorder, short touch to scroll.
    delay: 300,
    delayOnTouchOnly: true,
    touchStartThreshold: 5,
    onEnd: () => {
      const visibleOrder = Array.from(list.children).map(item => item.dataset.filename).filter(Boolean);
      // keep the hidden files' positions after the visible ones
      const hidden = (filesByWorkspace[workspaceId] || []).filter(f => f.hidden).map(f => f.filename);
      const order = visibleOrder.concat(hidden);

      const byName = Object.fromEntries((filesByWorkspace[workspaceId] || []).map(f => [f.filename, f]));
      filesByWorkspace[workspaceId] = order.map(name => byName[name]).filter(Boolean);
      saveFileOrder(workspaceId, order);
    }
  });
}

function saveFileOrder(workspaceId, filenames) {
  fetch('/api/v1/settings/order', {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ workspaceId, filenames })
  })
  .then(parseJsonResponse)
  .catch(err => {
    console.error("Failed to save the file order:", err);
    showErrorModal("Failed to update the file order: " + err.message);
  });
}

function setFileHidden(workspaceId, filename, hidden) {
  return putHidden({ workspaceId, filename, hidden })
    .then(() => loadWorkspaces());
}

// Shows or hides every file of a workspace
async function setAllFilesHidden(ws, hidden) {
  for (const file of filesByWorkspace[ws.id].filter(f => f.hidden !== hidden)) {
    await putHidden({ workspaceId: ws.id, filename: file.filename, hidden });
  }
  await loadWorkspaces();
}

function setWorkspaceHidden(ws, hidden) {
  return putHidden({ workspaceId: ws.id, filename: null, hidden })
    .then(() => loadWorkspaces());
}

function putHidden(body) {
  return fetch('/api/v1/settings/hidden', {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  })
  .then(parseJsonResponse)
  .catch(err => {
    console.error("Failed to change the visibility:", err);
    showErrorModal("Failed to change the visibility: " + err.message);
  });
}

// --- editor ---

// Resolves when the file is loaded
function selectFile(workspaceId, filename) {
  closeHistory();
  if (isCurrentFile(workspaceId, filename)) return Promise.resolve();

  // Save what was typed in the previous file before its content is replaced
  debouncedSave.flush();

  return pendingSaves
    .then(() => fetch(todoUrl(workspaceId, filename)))
    .then(parseJsonResponse)
    .then(dto => {
      currentFile = { ...dto, workspaceId };
      updateCachedFile(workspaceId, dto);
      updateFileIcon(workspaceId, dto); // the list may be older than the content
      markSelectedFile();

      editor.setValue(dto.content);
      setUnsavedChanges(false);
      applyEditPermission();
      addHighlighting();

      // Set focus to editor (end of first line)
      editor.focus();
      editor.setCursor(0, editor.getLine(0).length);
    })
    .catch(err => {
      console.log("Error loading file:", err);
      showErrorModal("Failed to load file: " + err.message);
    });
}

function clearEditor() {
  closeHistory();
  currentFile = null;
  editor.setValue("");
  setUnsavedChanges(false);
  applyEditPermission();
  markSelectedFile();
}

// Viewers get a read-only editor without the prefix buttons
function applyEditPermission() {
  const workspace = currentFile ? findWorkspace(currentFile.workspaceId) : null;
  const readOnly = currentFile != null && !canEdit(workspace);
  editor.setOption('readOnly', readOnly);
  document.body.classList.toggle('read-only', readOnly);
  document.getElementById('read-only-banner').classList.toggle('hidden', !readOnly);
}

// --- saving ---

function sendContentToBackend(content) {
  if (!currentFile || !canEdit(findWorkspace(currentFile.workspaceId))) return;

  // Keep a reference: the user may switch to another file before this save runs
  const file = currentFile;
  pendingSaves = pendingSaves.then(() => saveFile(file, content));
}

function saveFile(file, content, overwrite = false) {
  const headers = { 'Content-Type': 'text/plain' };
  if (file.version && !overwrite) {
    headers['If-Match'] = `"${file.version}"`;
  }

  return fetch(todoUrl(file.workspaceId, file.filename), {
    method: 'PUT',
    headers: headers,
    body: content
  })
  .then(parseJsonResponse)
  .then(dto => {
    updateFileIcon(file.workspaceId, dto);
    file.content = content;
    file.version = dto.version;
    updateCachedFile(file.workspaceId, { ...dto, content });
    if (currentFile === file && editor.getValue() === content) {
      setUnsavedChanges(false);
    }
  })
  .catch(err => {
    const status = err.response && err.response.status;
    if (status === 409) {
      return resolveConflict(file, content);
    }
    if (currentFile === file) showSaveStatus('failed');
    if (status === 401) {
      return; // handled in parseJsonResponse
    }
    if (status === 404) {
      showErrorModal(`"${file.filename}" was moved or deleted in the meantime, so your changes can't be saved. ` +
        "Copy them from the editor before you open another file.");
      if (currentFile === file) {
        currentFile = null; // stop saving, keep the text in the editor
        markSelectedFile();
      }
      loadWorkspaces();
      return;
    }
    console.log("Error saving file:", err);
    showErrorModal("Failed to save changes: " + err.message);
  });
}

// The file was changed somewhere else since it was loaded. Let the user decide which version to keep.
function resolveConflict(file, content) {
  return showConflictModal(file.filename).then(choice => {
    if (choice === 'overwrite') {
      return saveFile(file, content, true);
    }
    // Load the version from the server; only replace the editor if that file is still shown
    return fetch(todoUrl(file.workspaceId, file.filename))
      .then(parseJsonResponse)
      .then(dto => {
        file.content = dto.content;
        file.version = dto.version;
        updateFileIcon(file.workspaceId, dto);
        updateCachedFile(file.workspaceId, dto);
        if (currentFile === file) {
          debouncedSave.cancel();
          replaceEditorContentKeepingPosition(dto.content);
          setUnsavedChanges(false);
        }
      })
      .catch(err => {
        console.log("Error loading file:", err);
        showErrorModal("Failed to load file: " + err.message);
      });
  });
}

function updateFileIcon(workspaceId, dto) {
  const fileItem = document.querySelector(fileItemSelector(workspaceId, dto.filename));
  if (fileItem && dto.icon) {
    setFileIcon(fileItem.querySelector('.file-icon'), dto.icon);
  }
}

// Keep the cached file list in sync, the search works on it
function updateCachedFile(workspaceId, dto) {
  const cached = findCachedFile(workspaceId, dto.filename);
  if (cached) {
    cached.content = dto.content;
    cached.icon = dto.icon || cached.icon;
    cached.version = dto.version;
  }
}

// The refresh button: loads the open file and the file lists again. What was typed is saved first.
async function refreshAll() {
  const button = document.getElementById('refresh-button');
  if (button.disabled) return;
  button.disabled = true;
  button.firstElementChild.classList.add('fa-spin');
  const shown = new Promise(resolve => setTimeout(resolve, 400)); // long enough to be noticed
  try {
    await flushSaves();
    if (!hasUnsavedChanges) await reloadCurrentFile();
    await loadWorkspaces();
    await shown;
  } finally {
    button.disabled = false;
    button.firstElementChild.classList.remove('fa-spin');
  }
}

// Fetches the current file again, because it might have been edited on another device in the meantime.
// Resolves when it is loaded.
function reloadCurrentFile() {
  if (!currentFile) return;

  // A save failed (e.g. the session expired) - retry it instead of overwriting the editor.
  // If the file was changed elsewhere meanwhile, the save runs into the conflict dialog.
  if (hasUnsavedChanges) {
    debouncedSave();
    return;
  }

  const file = currentFile;
  const generation = editor.changeGeneration();

  return pendingSaves
    .then(() => fetch(todoUrl(file.workspaceId, file.filename)))
    .then(parseJsonResponse)
    .then(dto => {
      // The user switched files or already typed while the request was running - don't overwrite that
      if (currentFile !== file || !editor.isClean(generation)) return;

      updateFileIcon(file.workspaceId, dto);
      updateCachedFile(file.workspaceId, dto);
      currentFile.content = dto.content;
      currentFile.version = dto.version;

      if (dto.content !== editor.getValue()) {
        replaceEditorContentKeepingPosition(dto.content);
      }
    })
    .catch(err => {
      if (err.response && err.response.status === 404) {
        return; // moved or deleted - loadWorkspaces() reports it
      }
      console.log("Error reloading file:", err);
      showErrorModal("Failed to reload file: " + err.message);
    });
}

function replaceEditorContentKeepingPosition(content) {
  const cursor = editor.getCursor();
  const scrollInfo = editor.getScrollInfo();

  editor.setValue(content);
  // Undoing past the reload would bring back the outdated content and save it
  editor.clearHistory();

  editor.setCursor(cursor);
  editor.scrollTo(scrollInfo.left, scrollInfo.top);
}

// Waits until everything typed so far is saved (before renaming, moving or logging out)
async function flushSaves() {
  debouncedSave.flush();
  await pendingSaves;
}

async function parseJsonResponse(res) {
  if (res.status === 401) {
    handleUnauthorized();
  }
  if (!res.ok) {
    const errorText = await res.text();
    let errorMessage;
    try {
      const errorJson = JSON.parse(errorText);
      errorMessage = errorJson.errorMessage || "Unknown error";
    } catch {
      errorMessage = errorText || "Unknown error";
    }
    throw { response: res, message: errorMessage };
  }

  const contentType = res.headers.get("content-type");
  if (contentType && contentType.includes("application/json")) {
    return res.json();
  } else {
    return null;
  }
}

// The session is gone (logged out elsewhere or expired). Without unsaved changes go to the login page.
// With unsaved changes stay here, so they aren't lost, and let the user log in in a new tab.
function handleUnauthorized() {
  if (hasUnsavedChanges) {
    document.getElementById("session-expired-modal-overlay").classList.remove("hidden");
  } else {
    location.href = "/login.html?expired=1";
  }
}

// Only fires when the tab is shown or hidden (switching tabs/apps, unlocking the phone), not on clicks
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') {
    reloadCurrentFile();
    // other members may have added, moved or deleted files
    if (!hasUnsavedChanges) {
      loadWorkspaces();
    }
  } else {
    // Mobile browsers may freeze a hidden tab before the debounce timer fires
    debouncedSave.flush();
  }
});

// A page restored from the back/forward cache doesn't always fire visibilitychange
window.addEventListener('pageshow', event => {
  if (event.persisted) {
    reloadCurrentFile();
  }
});

// In auth mode "users" a login is needed first. Afterwards the editor starts as before.
fetch('/auth/status')
  .then(res => res.json())
  .then(status => {
    authMode = status.authMode;
    if (authMode === 'users') {
      if (!status.user) {
        location.replace('/login.html');
        return;
      }
      currentUser = status.user;
      showAccount(status.user);
    }
    document.body.classList.toggle('auth-users', authMode === 'users');
    loadWorkspaces(true);
  })
  .catch(err => {
    console.error("Failed to load the auth status:", err);
    showErrorModal("The server can't be reached: " + err.message);
  });
