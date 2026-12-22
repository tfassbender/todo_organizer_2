// Workspace menu, file menu (rename, copy, move, share, hide, delete) and the workspace dialog.

const NEW_WORKSPACE = '__new__';

// --- file menu ---

function openFileMenu(workspaceId, filename, anchor, x, y) {
  const ws = findWorkspace(workspaceId);
  const file = findCachedFile(workspaceId, filename);
  if (!ws || !file) return;

  const editable = canEdit(ws);
  const sharing = authMode === 'users';
  const items = [
    { label: 'Rename', icon: 'fa-pen', show: editable, action: () => showFileDialog('rename', workspaceId, filename) },
    { label: 'Copy…', icon: 'fa-copy', show: true, action: () => showFileDialog('copy', workspaceId, filename) },
    { label: 'Move to…', icon: 'fa-arrow-right-arrow-left', show: editable && sharing, action: () => showFileDialog('move', workspaceId, filename) },
    { label: 'Share…', icon: 'fa-user-plus', show: editable && sharing, action: () => showFileDialog('share', workspaceId, filename) },
    { label: 'History', icon: 'fa-clock-rotate-left', show: true, action: () => showHistory(workspaceId, filename) },
    { label: file.hidden ? 'Show' : 'Hide', icon: file.hidden ? 'fa-eye' : 'fa-eye-slash', show: !ws.hidden, action: () => hideFile(workspaceId, filename, !file.hidden) },
    { label: 'Delete', icon: 'fa-trash', show: editable, danger: true, action: () => deleteFile(workspaceId, filename) },
  ];
  openMenu(items, anchor, x, y);
}

function openWorkspaceMenu(workspaceId, anchor, x, y) {
  const ws = findWorkspace(workspaceId);
  if (!ws) return;
  const files = filesByWorkspace[workspaceId] || [];
  openMenu([
    { label: 'New file', icon: 'fa-plus', show: canEdit(ws), action: () => showNewFileModal(workspaceId) },
    { label: 'Show all files', icon: 'fa-eye', show: true, disabled: ws.hidden || files.every(f => !f.hidden), action: () => setAllFilesHidden(ws, false) },
    { label: 'Hide all files', icon: 'fa-eye-slash', show: true, disabled: ws.hidden || files.every(f => f.hidden), action: () => setAllFilesHidden(ws, true) },
    { label: 'Trash', icon: 'fa-trash-can', show: true, action: () => showTrash(workspaceId) },
    { label: ws.role === 'owner' ? 'Edit workspace' : 'Members', icon: ws.role === 'owner' ? 'fa-cog' : 'fa-users', show: !ws.personal, action: () => showWorkspaceDialog(workspaceId) },
  ], anchor, x, y);
}

// items: { label, icon, show, disabled, danger, action }. Opens at x/y, or below the anchor.
function openMenu(items, anchor, x, y) {
  closeFileMenu();
  const menu = document.createElement('div');
  menu.id = 'file-menu';
  menu.className = 'file-menu';
  items.filter(item => item.show).forEach(item => {
    const button = document.createElement('button');
    button.innerHTML = `<i class="fas ${item.icon}"></i> `;
    button.appendChild(document.createTextNode(item.label));
    if (item.danger) button.classList.add('danger');
    button.disabled = !!item.disabled;
    button.addEventListener('click', event => {
      event.stopPropagation();
      closeFileMenu();
      item.action();
    });
    menu.appendChild(button);
  });
  document.body.appendChild(menu);

  // place it at the click position, or below the button - but always inside the window
  const rect = anchor.getBoundingClientRect();
  const left = x !== undefined ? x : rect.right - menu.offsetWidth;
  const top = y !== undefined ? y : rect.bottom;
  menu.style.left = `${Math.max(4, Math.min(left, window.innerWidth - menu.offsetWidth - 4))}px`;
  menu.style.top = `${Math.max(4, Math.min(top, window.innerHeight - menu.offsetHeight - 4))}px`;

  setTimeout(() => document.addEventListener('click', closeFileMenu, { once: true }));
}

function closeFileMenu() {
  document.getElementById('file-menu')?.remove();
}

function hideFile(workspaceId, filename, hidden) {
  setFileHidden(workspaceId, filename, hidden);
}

async function deleteFile(workspaceId, filename) {
  const ws = findWorkspace(workspaceId);
  const others = ws.members.length - 1;
  const warning = others > 0 ? ` It is also deleted for the ${others} other member${others > 1 ? 's' : ''} of "${ws.name}".` : '';
  if (!await showConfirmModal({ title: 'Delete file?', message: `"${filename}" is moved to the trash.${warning}`, confirm: 'Delete', danger: true })) return;

  if (isCurrentFile(workspaceId, filename)) {
    await flushSaves();
  }
  try {
    const trashed = await fetch(todoUrl(workspaceId, filename), { method: 'DELETE' }).then(parseJsonResponse);
    if (isCurrentFile(workspaceId, filename)) {
      clearEditor();
    }
    await loadWorkspaces(true);
    showToast(`"${filename}" was deleted.`, { label: 'Undo', run: () => undoDelete(workspaceId, trashed.id) });
  } catch (err) {
    showErrorModal("Failed to delete the file: " + err.message);
  }
}

// --- rename / copy / move / share dialog ---

let fileDialogState = null;

// mode: rename | copy | move | share
function showFileDialog(mode, workspaceId, filename) {
  fileDialogState = { mode, workspaceId, filename };
  const titles = { rename: 'Rename file', copy: 'Copy file', move: 'Move file', share: 'Share file' };
  const buttons = { rename: 'Rename', copy: 'Copy', move: 'Move', share: 'Share' };

  document.getElementById('file-dialog-title').textContent = titles[mode];
  document.getElementById('file-dialog-submit').textContent = buttons[mode];
  document.getElementById('file-dialog-error').textContent = '';

  const nameInput = document.getElementById('file-dialog-name');
  nameInput.value = mode === 'copy' ? `${filename} (copy)` : filename;

  // the target workspace: not for rename; "share" preselects a new workspace
  const select = document.getElementById('file-dialog-workspace');
  select.innerHTML = '';
  workspaces.filter(canEdit).forEach(ws => {
    const option = document.createElement('option');
    option.value = ws.id;
    option.textContent = workspaceLabel(ws);
    select.appendChild(option);
  });
  if (authMode === 'users') {
    const option = document.createElement('option');
    option.value = NEW_WORKSPACE;
    option.textContent = 'New workspace…';
    select.appendChild(option);
  }
  const preselect = mode === 'share' ? NEW_WORKSPACE : (canEdit(findWorkspace(workspaceId)) ? workspaceId : select.options[0]?.value);
  select.value = preselect;
  document.getElementById('file-dialog-workspace-row').classList.toggle('hidden', mode === 'rename');

  document.getElementById('file-dialog-new-workspace-name').value = mode === 'share' ? filename : '';
  document.getElementById('file-dialog-member-email').value = '';
  document.getElementById('file-dialog-member-role').value = 'editor';
  updateFileDialogNewWorkspace();

  document.getElementById('file-dialog-overlay').classList.remove('hidden');
  (mode === 'share' ? document.getElementById('file-dialog-member-email') : nameInput).focus();
}

function updateFileDialogNewWorkspace() {
  const isNew = document.getElementById('file-dialog-workspace').value === NEW_WORKSPACE;
  document.getElementById('file-dialog-new-workspace').classList.toggle('hidden', !isNew);
}

async function submitFileDialog() {
  const { mode, workspaceId, filename } = fileDialogState;
  const errorEl = document.getElementById('file-dialog-error');
  errorEl.textContent = '';

  const targetFilename = document.getElementById('file-dialog-name').value.trim();
  let targetWorkspace = mode === 'rename' ? workspaceId : document.getElementById('file-dialog-workspace').value;
  if (!targetFilename) {
    errorEl.textContent = 'Please enter a name.';
    return;
  }

  const source = findWorkspace(workspaceId);
  const action = mode === 'copy' ? 'copy' : 'move';
  if (action === 'move' && targetWorkspace !== workspaceId) {
    const others = source.members.filter(m => !currentUser || m.userId !== currentUser.id).length;
    if (others > 0 && !await showConfirmModal({
      title: 'Move file?',
      message: `${others} other member${others > 1 ? 's' : ''} of "${source.name}" will lose access to "${filename}".`,
      confirm: 'Move anyway', danger: true
    })) {
      return;
    }
  }

  const submit = document.getElementById('file-dialog-submit');
  submit.disabled = true;
  try {
    if (targetWorkspace === NEW_WORKSPACE) {
      targetWorkspace = await createWorkspaceWithMember(
        document.getElementById('file-dialog-new-workspace-name').value,
        document.getElementById('file-dialog-member-email').value.trim(),
        document.getElementById('file-dialog-member-role').value);
    }

    const wasCurrent = isCurrentFile(workspaceId, filename);
    if (wasCurrent && action === 'move') {
      closeHistory();
      await flushSaves();
    }

    const dto = await fetch(`${todoUrl(workspaceId, filename)}/${action}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ targetWorkspace, targetFilename })
    }).then(parseJsonResponse);

    document.getElementById('file-dialog-overlay').classList.add('hidden');
    if (wasCurrent && action === 'move') {
      // keep editing the same file under its new name or in its new workspace
      currentFile = { ...dto, workspaceId: targetWorkspace };
    }
    await loadWorkspaces();
    if (action === 'copy' || targetWorkspace !== workspaceId) {
      selectFile(targetWorkspace, dto.filename);
    }
    applyEditPermission();
  } catch (err) {
    if (err.response && err.response.status === 409) {
      errorEl.textContent = `${err.message}. Choose another name.`;
      const nameInput = document.getElementById('file-dialog-name');
      nameInput.value = `${targetFilename} (copy)`;
      nameInput.focus();
    } else {
      errorEl.textContent = err.message || 'Something went wrong.';
    }
    // a new workspace was created before the error - offer it from now on
    await loadWorkspaces();
  } finally {
    submit.disabled = false;
  }
}

// Creates a workspace and adds one member (if an email is given). Returns the new workspace id.
async function createWorkspaceWithMember(name, email, role) {
  if (!name || !name.trim()) {
    throw { message: 'Please enter a name for the new workspace.' };
  }
  const ws = await postJson('/api/v1/workspaces', { name: name.trim() });
  if (email) {
    try {
      await postJson(`${workspaceUrl(ws.id)}/members`, { email, role });
    } catch (err) {
      // the workspace exists now - the file goes there, the member can be added in the workspace dialog
      showErrorModal(`The workspace "${ws.name}" was created, but ${email} couldn't be added: ${err.message}`);
    }
  }
  return ws.id;
}

function postJson(url, body, method = 'POST') {
  return fetch(url, {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  }).then(parseJsonResponse);
}

// --- new workspace ---

function showNewWorkspaceModal() {
  document.getElementById('new-workspace-name').value = '';
  document.getElementById('new-workspace-error').textContent = '';
  document.getElementById('new-workspace-overlay').classList.remove('hidden');
  document.getElementById('new-workspace-name').focus();
}

async function submitNewWorkspace() {
  const name = document.getElementById('new-workspace-name').value.trim();
  if (!name) return;
  try {
    const ws = await postJson('/api/v1/workspaces', { name });
    document.getElementById('new-workspace-overlay').classList.add('hidden');
    await loadWorkspaces();
    showWorkspaceDialog(ws.id);
  } catch (err) {
    document.getElementById('new-workspace-error').textContent = err.message;
  }
}

// --- workspace dialog: name, members, roles, leave, delete ---

let workspaceDialogId = null;

function showWorkspaceDialog(workspaceId) {
  workspaceDialogId = workspaceId;
  renderWorkspaceDialog();
  document.getElementById('workspace-dialog-overlay').classList.remove('hidden');
}

function renderWorkspaceDialog() {
  const ws = findWorkspace(workspaceDialogId);
  if (!ws) {
    document.getElementById('workspace-dialog-overlay').classList.add('hidden');
    return;
  }
  const owner = ws.role === 'owner';
  document.getElementById('workspace-dialog-error').textContent = '';

  const nameInput = document.getElementById('workspace-dialog-name');
  nameInput.value = ws.name;
  nameInput.disabled = !owner;
  document.getElementById('workspace-dialog-rename').classList.toggle('hidden', !owner);

  const list = document.getElementById('workspace-dialog-members');
  list.innerHTML = '';
  ws.members.forEach(member => {
    const row = document.createElement('div');
    row.className = 'member-row';

    const name = document.createElement('span');
    name.className = 'member-name';
    name.textContent = member.displayName + (currentUser && member.userId === currentUser.id ? ' (you)' : '');
    row.appendChild(name);

    if (owner) {
      const role = document.createElement('select');
      ['owner', 'editor', 'viewer'].forEach(r => {
        const option = document.createElement('option');
        option.value = r;
        option.textContent = r;
        role.appendChild(option);
      });
      role.value = member.role;
      role.addEventListener('change', () => changeMemberRole(ws.id, member.userId, role.value));
      row.appendChild(role);

      if (!currentUser || member.userId !== currentUser.id) {
        const remove = document.createElement('button');
        remove.className = 'ghost';
        remove.title = 'Remove from the workspace';
        remove.innerHTML = '<i class="fas fa-user-minus"></i>';
        remove.addEventListener('click', () => removeMember(ws, member));
        row.appendChild(remove);
      }
    } else {
      const role = document.createElement('span');
      role.className = 'member-role';
      role.textContent = member.role;
      row.appendChild(role);
    }
    list.appendChild(row);
  });

  document.getElementById('workspace-dialog-add').classList.toggle('hidden', !owner);
  document.getElementById('workspace-dialog-delete').classList.toggle('hidden', !owner);
  document.getElementById('workspace-dialog-hide').textContent = ws.hidden ? 'Show in sidebar' : 'Hide from sidebar';
}

async function workspaceDialogAction(action) {
  const errorEl = document.getElementById('workspace-dialog-error');
  errorEl.textContent = '';
  try {
    await action();
    await loadWorkspaces();
    renderWorkspaceDialog();
  } catch (err) {
    renderWorkspaceDialog();
    errorEl.textContent = err.message || 'Something went wrong.';
  }
}

function renameWorkspace() {
  const name = document.getElementById('workspace-dialog-name').value.trim();
  workspaceDialogAction(() => postJson(workspaceUrl(workspaceDialogId), { name }, 'PUT'));
}

function addMember() {
  const emailInput = document.getElementById('workspace-dialog-email');
  const email = emailInput.value.trim();
  if (!email) return;
  const role = document.getElementById('workspace-dialog-role').value;
  workspaceDialogAction(async () => {
    await postJson(`${workspaceUrl(workspaceDialogId)}/members`, { email, role });
    emailInput.value = '';
  });
}

function changeMemberRole(workspaceId, userId, role) {
  workspaceDialogAction(() => postJson(`${workspaceUrl(workspaceId)}/members/${encodeURIComponent(userId)}`, { role }, 'PUT'));
}

async function removeMember(ws, member) {
  if (!await showConfirmModal({ title: 'Remove member?', message: `${member.displayName} loses access to the files of "${ws.name}".`, confirm: 'Remove', danger: true })) return;
  workspaceDialogAction(() => fetch(`${workspaceUrl(ws.id)}/members/${encodeURIComponent(member.userId)}`, { method: 'DELETE' }).then(parseJsonResponse));
}

async function leaveWorkspace() {
  const ws = findWorkspace(workspaceDialogId);
  if (!await showConfirmModal({ title: 'Leave workspace?', message: `You lose access to the files of "${ws.name}".`, confirm: 'Leave', danger: true })) return;
  workspaceDialogAction(async () => {
    await flushSaves();
    await fetch(`${workspaceUrl(ws.id)}/members/${encodeURIComponent(currentUser.id)}`, { method: 'DELETE' }).then(parseJsonResponse);
    if (currentFile && currentFile.workspaceId === ws.id) clearEditor();
  });
}

async function deleteWorkspace() {
  const ws = findWorkspace(workspaceDialogId);
  const count = (filesByWorkspace[ws.id] || []).length;
  if (!await showConfirmModal({
    title: 'Delete workspace?',
    message: `"${ws.name}" is deleted with its ${count} file${count === 1 ? '' : 's'}. All members lose access. This can't be undone.`,
    confirm: 'Delete', danger: true
  })) return;
  workspaceDialogAction(async () => {
    await fetch(workspaceUrl(ws.id), { method: 'DELETE' }).then(parseJsonResponse);
    if (currentFile && currentFile.workspaceId === ws.id) clearEditor();
  });
}

function toggleWorkspaceHiddenFromDialog() {
  const ws = findWorkspace(workspaceDialogId);
  workspaceDialogAction(() => putHidden({ workspaceId: ws.id, filename: null, hidden: !ws.hidden }));
}

// --- wiring ---

document.addEventListener('DOMContentLoaded', () => {
  document.getElementById('file-dialog-workspace').addEventListener('change', updateFileDialogNewWorkspace);
  document.getElementById('file-dialog-form').addEventListener('submit', event => {
    event.preventDefault();
    submitFileDialog();
  });
  document.getElementById('file-dialog-cancel').addEventListener('click', () => {
    document.getElementById('file-dialog-overlay').classList.add('hidden');
  });

  document.getElementById('new-workspace-button').addEventListener('click', showNewWorkspaceModal);
  document.getElementById('new-workspace-form').addEventListener('submit', event => {
    event.preventDefault();
    submitNewWorkspace();
  });
  document.getElementById('new-workspace-cancel').addEventListener('click', () => {
    document.getElementById('new-workspace-overlay').classList.add('hidden');
  });

  document.getElementById('workspace-dialog-rename').addEventListener('click', renameWorkspace);
  document.getElementById('workspace-dialog-add-form').addEventListener('submit', event => {
    event.preventDefault();
    addMember();
  });
  document.getElementById('workspace-dialog-leave').addEventListener('click', leaveWorkspace);
  document.getElementById('workspace-dialog-delete').addEventListener('click', deleteWorkspace);
  document.getElementById('workspace-dialog-hide').addEventListener('click', toggleWorkspaceHiddenFromDialog);
  document.getElementById('workspace-dialog-close').addEventListener('click', () => {
    document.getElementById('workspace-dialog-overlay').classList.add('hidden');
  });

  document.getElementById('show-hidden-button').addEventListener('click', toggleShowHidden);
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape') closeFileMenu();
  });
});
