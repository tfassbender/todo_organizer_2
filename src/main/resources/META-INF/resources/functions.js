let modalOverlay;
let inputField;

let errorModalOverlay;
let errorModalMessage;

let openFileModal;
let selectedToOpen = null;

document.addEventListener("DOMContentLoaded", () => {
  // Hook up modal references
  modalOverlay = document.getElementById("modal-overlay");
  inputField = document.getElementById("new-filename-input");

  document.getElementById("new-file-button").addEventListener("click", () => {
    showNewFileModal();
  });

  inputField.addEventListener("keydown", (event) => {
    if (event.key === "Enter") {
      event.preventDefault(); // Prevent form submit or other default behavior
      const filename = inputField.value.trim();
      if (!filename) return;
      modalOverlay.classList.add("hidden");
      createNewTodo(filename);
    }
  });

  document.getElementById("create-file-btn").addEventListener("click", () => {
    const filename = inputField.value.trim();
    if (!filename) return;
    modalOverlay.classList.add("hidden");
    createNewTodo(filename);
  });

  document.getElementById("cancel-modal-btn").addEventListener("click", () => {
    modalOverlay.classList.add("hidden");
  });

  // Close modal on Escape key
  document.addEventListener("keydown", (event) => {
    if (event.key === "Escape") {
      closeAllModals();
    }
  });

  // Error modal setup
  errorModalOverlay = document.getElementById("error-modal-overlay");
  errorModalMessage = document.getElementById("error-modal-message");

  document.getElementById("error-modal-ok-btn").addEventListener("click", () => {
    errorModalOverlay.classList.add("hidden");
  });

  // Open file modal setup
  openFileModal = document.getElementById("open-file-modal");
  document.getElementById("open-file-button").addEventListener("click", showOpenFileModal);
  document.getElementById("confirm-open-btn").addEventListener("click", openFile);
  document.getElementById("cancel-open-btn").addEventListener("click", () => {
    openFileModal.classList.add("hidden");
    selectedToOpen = null;
  });

  // toolbar button setup
  initTouchToolbarSetting();

  // Open settings modal
  document.getElementById("settings-button")?.addEventListener("click", openSettingsModal);

  // Sidebar collapse/expand buttons
  document.getElementById("collapse-sidebar-button")?.addEventListener("click", collapseSidebar);
  document.getElementById("expand-sidebar-button")?.addEventListener("click", expandSidebar);

  // Save settings
  document.getElementById("save-settings-btn")?.addEventListener("click", () => {
    const newSetting = document.getElementById("touch-toolbar-toggle").checked;
    localStorage.setItem("showTouchButtons", String(newSetting));
    closeSettingsModal();
    toggleTouchToolbar(newSetting); // Apply immediately
  });

  // Cancel settings
  document.getElementById("cancel-settings-btn")?.addEventListener("click", closeSettingsModal);

  // submit password for authentication
  document.getElementById("auth-submit-button").addEventListener("click", async () => {
      const password = document.getElementById("auth-password").value;
      const statusEl = document.getElementById("auth-status");
      statusEl.textContent = "";
      statusEl.className = "auth-status";

      try {
          const res = await fetch("/auth/login", {
              method: "POST",
              headers: {
                  "Content-Type": "application/json"
              },
              body: JSON.stringify({ password })
          });

          if (res.ok) {
              statusEl.textContent = "Login successful";
              statusEl.classList.add("success");
              location.reload();
          } else {
              statusEl.textContent = "Invalid password";
              statusEl.classList.add("error");
          }
      } catch (err) {
          statusEl.textContent = "Error during login";
          statusEl.classList.add("error");
      }
  });

  // logout button
  document.getElementById('logout-button').addEventListener('click', () => {
    fetch('/auth/logout', {
      method: 'POST',
      credentials: 'include' // Important to send the cookie
    })
    .then(res => {
      const statusEl = document.getElementById("auth-status");
      if (res.ok) {
        statusEl.textContent = "Logged out successfully";
        location.reload(); // or redirect to login if you add one
      } else {
        statusEl.textContent = "Failed to log out";
        statusEl.classList.add("error");
      }
    });
  });

  // toggle line prefixes with buttons
  document.getElementById("toggle-done-btn").addEventListener("click", () => {
     toggleLinePrefix(window.cm, "/ ");
  });
  document.getElementById("toggle-comment-btn").addEventListener("click", () => {
     toggleLinePrefix(window.cm, "// ");
  });
  document.getElementById("toggle-question-btn").addEventListener("click", () => {
     toggleLinePrefix(window.cm, "? ");
  });
  document.getElementById("toggle-important-btn").addEventListener("click", () => {
     toggleLinePrefix(window.cm, "! ");
  });
  document.getElementById("toggle-headline-btn").addEventListener("click", () => {
     toggleLinePrefix(window.cm, "# ");
  });
  document.getElementById("toggle-dash-btn").addEventListener("click", () => {
      toggleLinePrefix(window.cm, "/- ");
  });

  // On small screens the sidebar overlays the editor, so it starts collapsed
  if (window.matchMedia("(max-width: 768px)").matches) {
    collapseSidebar();
  }
});

function showNewFileModal() {
  modalOverlay.classList.remove("hidden");
  inputField.value = "";
  inputField.focus();
}

function createNewTodo(filename) {
  fetch(`/todos/${encodeURIComponent(filename)}`, {method: "POST"})
    .then(parseJsonResponse)
    .then(newFileDto => {
      openedFiles.push(newFileDto);

      const fileList = document.getElementById('file-list');
      const item = createFileItem(newFileDto);
      fileList.appendChild(item);

      selectFile(newFileDto);
    })
    .catch(err => {
      console.log("Error creating new file:", err);
      showErrorModal("Failed to create new file: " + err.message);
    });
}

function createFileItem(file) {
  const item = document.createElement('div');
  item.className = 'file-item';
  item.dataset.filename = file.filename;

  if (file.icon) {
    const icon = document.createElement('img');
    icon.src = `/icons/${file.icon}`;
    icon.alt = 'icon';
    icon.className = 'file-icon';
    item.appendChild(icon);
  }

  const text = document.createElement('span');
  text.textContent = file.filename;
  item.appendChild(text);

  item.addEventListener('click', () => {
    selectFile(file);
  });

  // Add close button
  const closeButton = document.createElement('button');
  closeButton.className = 'file-close-button';
  closeButton.innerHTML = '&times;'; // × symbol
  closeButton.title = 'Close file';
  closeButton.addEventListener('click', (event) => {
    event.stopPropagation(); // Prevent triggering file select
    closeFile(file.filename, item);
  });
  item.appendChild(closeButton);

  return item;
}

function showErrorModal(message) {
  errorModalMessage.textContent = message;
  errorModalOverlay.classList.remove("hidden");
}

// Asks whether to overwrite a file that was changed elsewhere. Resolves to 'overwrite' or 'reload'.
// Closing the modal (e.g. with Escape) counts as 'reload', so nothing is overwritten without a decision.
function showConflictModal(filename) {
  const overlay = document.getElementById("conflict-modal-overlay");
  document.getElementById("conflict-modal-message").textContent =
    `"${filename}" was changed on another device or tab since you loaded it. ` +
    "Keep your version (overwrites the other change) or load the other version (discards your recent edits)?";
  overlay.classList.remove("hidden");

  return new Promise(resolve => {
    const overwriteBtn = document.getElementById("conflict-overwrite-btn");
    const reloadBtn = document.getElementById("conflict-reload-btn");

    const finish = choice => {
      overwriteBtn.removeEventListener("click", onOverwrite);
      reloadBtn.removeEventListener("click", onReload);
      observer.disconnect();
      overlay.classList.add("hidden");
      resolve(choice);
    };
    const onOverwrite = () => finish("overwrite");
    const onReload = () => finish("reload");
    // closeAllModals() just hides the overlay
    const observer = new MutationObserver(() => {
      if (overlay.classList.contains("hidden")) finish("reload");
    });

    overwriteBtn.addEventListener("click", onOverwrite);
    reloadBtn.addEventListener("click", onReload);
    observer.observe(overlay, { attributes: true, attributeFilter: ["class"] });
  });
}

function showOpenFileModal() {
  const fileListEl = document.getElementById("open-file-list");
  fileListEl.innerHTML = "";
  selectedToOpen = null;

  fetch("/todos?no-content")
    .then(parseJsonResponse)
    .then(allFiles => {
      // Filter out opened files
      const openedFilenames = openedFiles.map(file => file.filename);
      const unopenedFiles = allFiles.filter(file => !openedFilenames.includes(file.filename));

      const select = document.getElementById("open-file-list");
      select.innerHTML = ""; // Clear previous options

      if (unopenedFiles.length === 0) {
        const option = document.createElement("option");
        option.textContent = "All files are already opened";
        option.disabled = true;
        select.appendChild(option);

        // If no unopened files, hide the button and return
        if (unopenedFiles.length === 0) {
          document.getElementById("confirm-open-btn").style.display = "none";
        }
      } else {
        unopenedFiles.forEach(file => {
          const item = document.createElement("div");
          item.textContent = file.filename || file; // support old or new format
          item.addEventListener("click", () => {
            document.querySelectorAll("#open-file-list div").forEach(el => el.classList.remove("selected"));
            item.classList.add("selected");
            selectedToOpen = file.filename || file;
          });
          fileListEl.appendChild(item);
        });

        // The button might be hidden (if no files were available before), so show it now
        document.getElementById("confirm-open-btn").style.display = "inherit";
      }

      openFileModal.classList.remove("hidden");
    })
    .catch(err => {
      console.log("Error loading file list:", err);
      showErrorModal("Failed to load file list: " + err.message);
    });
}

function openFile() {
  if (!selectedToOpen) {
    return;
  }

  fetch(`/todos/opened/${encodeURIComponent(selectedToOpen)}`, {method: "POST"})
    .then(parseJsonResponse)
    .then(fileDto => {
      openedFiles.push(fileDto);

      const fileList = document.getElementById('file-list');
      const item = createFileItem(fileDto);
      fileList.appendChild(item);

      selectFile(fileDto);
      openFileModal.classList.add("hidden");
    })
    .catch(err => {
      console.log("Failed to open file:", err);
      showErrorModal("Failed to open file: " + err.message);
    });
}

function toggleTouchToolbar(show) {
    const toolbar = document.getElementById("editor-toolbar");
    if (show) {
        toolbar.classList.remove("hidden");
    } else {
        toolbar.classList.add("hidden");
    }
}

function initTouchToolbarSetting() {
    const savedSetting = localStorage.getItem("showTouchButtons");
    const isTouch = 'ontouchstart' in window || navigator.maxTouchPoints > 0;

    if (savedSetting === null && isTouch) {
        localStorage.setItem("showTouchButtons", "true");
    }

    toggleTouchToolbar(localStorage.getItem("showTouchButtons") === "true");
}

function openSettingsModal() {
  document.getElementById("settings-modal-overlay").classList.remove("hidden");
  const showToolbar = localStorage.getItem("showTouchButtons") === "true";
  document.getElementById("touch-toolbar-toggle").checked = showToolbar;

  // Fetch version info
  fetch("/todos/version")
    .then(res => res.json())
    .then(data => {
      document.getElementById("app-version").textContent = data.version || "Unknown";
    })
    .catch(err => {
      console.error("Failed to load version:", err);
      document.getElementById("app-version").textContent = "Error";
    });
}

function closeSettingsModal() {
  document.getElementById("settings-modal-overlay").classList.add("hidden");
}

function closeAllModals() {
   document.querySelectorAll(".modal-overlay").forEach(modal => {
     modal.classList.add("hidden");
   });
 }

function collapseSidebar() {
  const sidebar = document.getElementById("file-list-wrapper");
  const expandButton = document.getElementById("expand-sidebar-button");

  sidebar.classList.add("collapsed");
  expandButton.classList.remove("hidden");
}

function expandSidebar() {
  const sidebar = document.getElementById("file-list-wrapper");
  const expandButton = document.getElementById("expand-sidebar-button");

  sidebar.classList.remove("collapsed");
  expandButton.classList.add("hidden");
}

