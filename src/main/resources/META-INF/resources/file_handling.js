let currentFile = null;
var openedFiles = [];

// Saves run one after another, so each PUT carries the version returned by the previous one.
// Loading a file also waits for it, so it never reads a state older than the last save.
let pendingSaves = Promise.resolve();

// True while the editor holds changes the server doesn't have yet (pending or failed save).
// Then a reload must not replace the editor content, and an expired session must not redirect.
let hasUnsavedChanges = false;

function loadFileList() {
  fetch('/todos/opened')
    .then(parseJsonResponse)
    .then(files => {
      openedFiles = files; // Save for later search
      const fileList = document.getElementById('file-list');
      fileList.innerHTML = '';

      files.forEach(file => {
        const item = createFileItem(file);
        fileList.appendChild(item);
      });
    })
    .then(() => {
        // If there's a current file, select it
        if (openedFiles.length > 0) {
            selectFile(openedFiles[0]);
        }
    })
    .catch(err => {
      console.warn("Error loading file list:", err);
      showErrorModal("Failed to load file list: " + err.message);
    });

    initializeDragAndDrop();
}

function selectFile(file) {
  if (currentFile != null && file.filename === currentFile.filename) return;

  // Save what was typed in the previous file before its content is replaced
  debouncedSave.flush();

  pendingSaves
    .then(() => fetch(`/todos/${encodeURIComponent(file.filename)}`))
    .then(parseJsonResponse)
    .then(dto => {
      currentFile = dto;

      // Update selection UI
      document.querySelectorAll('.file-item').forEach(el => el.classList.remove('selected'));
      const selectedElement = document.querySelector(`.file-item[data-filename="${CSS.escape(dto.filename)}"]`);
      if (selectedElement) {
        selectedElement.classList.add('selected');
      }

      // Update editor content and file title
      editor.setValue(dto.content);
      hasUnsavedChanges = false;
      addHighlighting();

      const titleEl = document.querySelector('.file-title');
      if (titleEl) {
        titleEl.textContent = dto.filename;
      }

      // Set focus to editor (end of first line)
      editor.focus();
      editor.setCursor(0, editor.getLine(0).length);
    })
    .catch(err => {
      console.log("Error loading file:", err);
      showErrorModal("Failed to load file: " + err.message);
    });
}

function closeFile(filename, element) {
  debouncedSave.flush();

  fetch(`/todos/opened/${encodeURIComponent(filename)}`, {
    method: "DELETE"
  })
  .then(res => {
    if (!res.ok) throw new Error("Failed to close file");

    // Remove from openedFiles list
    const index = openedFiles.findIndex(f => f.filename === filename);
    if (index !== -1) openedFiles.splice(index, 1);

    // Remove element from DOM
    element.remove();

    // If currentFile is the one we closed, reset editor
    if (currentFile && currentFile.filename === filename) {
      currentFile = null;
      editor.setValue("");
      hasUnsavedChanges = false;
    }
  })
  .catch(err => {
    console.error("Error closing file:", err);
    showErrorModal("Failed to close file: " + err.message);
  });
}


function sendContentToBackend(content) {
  if (!currentFile) return;

  // Keep a reference: the user may switch to another file before this save runs
  const file = currentFile;
  pendingSaves = pendingSaves.then(() => saveFile(file, content));
}

function saveFile(file, content, overwrite = false) {
  const headers = { 'Content-Type': 'text/plain' };
  if (file.version && !overwrite) {
    headers['If-Match'] = `"${file.version}"`;
  }

  return fetch(`/todos/${encodeURIComponent(file.filename)}`, {
    method: 'PUT',
    headers: headers,
    body: content
  })
  .then(parseJsonResponse)
  .then(dto => {
    updateFileIcon(dto);
    updateCachedContent(dto.filename, content);
    file.content = content;
    file.version = dto.version;
    if (currentFile === file && editor.getValue() === content) {
      hasUnsavedChanges = false;
    }
  })
  .catch(err => {
    if (err.response && err.response.status === 409) {
      return resolveConflict(file, content);
    }
    if (err.response && err.response.status === 401) {
      return; // handled in parseJsonResponse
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
    return fetch(`/todos/${encodeURIComponent(file.filename)}`)
      .then(parseJsonResponse)
      .then(dto => {
        file.content = dto.content;
        file.version = dto.version;
        updateFileIcon(dto);
        updateCachedContent(dto.filename, dto.content);
        if (currentFile === file) {
          debouncedSave.cancel();
          replaceEditorContentKeepingPosition(dto.content);
          hasUnsavedChanges = false;
        }
      })
      .catch(err => {
        console.log("Error loading file:", err);
        showErrorModal("Failed to load file: " + err.message);
      });
  });
}

function updateFileIcon(dto) {
  const fileItem = document.querySelector(`.file-item[data-filename="${CSS.escape(dto.filename)}"]`);
  if (fileItem && dto.icon) {
    fileItem.querySelector('.file-icon').src = "icons/" + dto.icon;
  }
}

// Keep the openedFiles cache in sync, the search works on it
function updateCachedContent(filename, content) {
  const cachedFile = openedFiles.find(f => f.filename === filename);
  if (cachedFile) {
    cachedFile.content = content;
  }
}

// Fetches the current file again, because it might have been edited on another device in the meantime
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

  pendingSaves
    .then(() => fetch(`/todos/${encodeURIComponent(file.filename)}`))
    .then(parseJsonResponse)
    .then(dto => {
      // The user switched files or already typed while the request was running - don't overwrite that
      if (currentFile !== file || !editor.isClean(generation)) return;

      updateFileIcon(dto);
      updateCachedContent(dto.filename, dto.content);
      currentFile.content = dto.content;
      currentFile.version = dto.version;

      if (dto.content !== editor.getValue()) {
        replaceEditorContentKeepingPosition(dto.content);
      }
    })
    .catch(err => {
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

function initializeDragAndDrop() {
  const fileList = document.getElementById('file-list');
  new Sortable(fileList, {
    animation: 150,
    ghostClass: 'drag-ghost',
    // Without a delay every attempt to scroll the file list on a touch screen
    // starts a drag instead. Long press to reorder, short touch to scroll.
    delay: 300,
    delayOnTouchOnly: true,
    touchStartThreshold: 5,
    onEnd: (evt) => {
      // Grab the new order from the DOM
      const newOrder = Array.from(fileList.children)
        .map(item => item.dataset.filename)
        .filter(Boolean);

      // Send to backend
      sendNewOrderToBackend(newOrder);
    }
  });
}

function sendNewOrderToBackend(order) {
  fetch('/todos/order', {
    method: 'PUT',
    headers: {
      'Content-Type': 'application/json'
    },
    body: JSON.stringify(order) // Array of filenames in new order
  })
  .then(parseJsonResponse)
  .catch(err => {
    console.error("Failed to send new file order to backend:", err);
    showErrorModal("Failed to update file order: " + err.message);
  });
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
    if (status.authMode === 'users') {
      if (!status.user) {
        location.replace('/login.html');
        return;
      }
      showAccount(status.user);
    }
    loadFileList();
  })
  .catch(err => {
    console.error("Failed to load the auth status:", err);
    showErrorModal("The server can't be reached: " + err.message);
  });
