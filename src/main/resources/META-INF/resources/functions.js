let modalOverlay;
let inputField;

let errorModalOverlay;
let errorModalMessage;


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

  // toolbar button setup
  initTouchToolbarSetting();

  // Open settings modal
  document.getElementById("settings-button")?.addEventListener("click", openSettingsModal);

  // Sidebar collapse/expand buttons
  document.getElementById("collapse-sidebar-button")?.addEventListener("click", collapseSidebar);
  document.getElementById("expand-sidebar-button")?.addEventListener("click", expandSidebar);
  document.getElementById("sidebar-backdrop").addEventListener("click", collapseSidebar);

  document.getElementById("refresh-button").addEventListener("click", refreshAll);
  document.getElementById("file-header-menu").addEventListener("click", event => {
    event.stopPropagation();
    if (currentFile) openFileMenu(currentFile.workspaceId, currentFile.filename, event.currentTarget);
  });

  // Save settings
  document.getElementById("save-settings-btn")?.addEventListener("click", () => {
    const newSetting = document.getElementById("touch-toolbar-toggle").checked;
    localStorage.setItem("showTouchButtons", String(newSetting));
    closeSettingsModal();
    toggleTouchToolbar(newSetting); // Apply immediately
  });

  // Cancel settings
  document.getElementById("cancel-settings-btn")?.addEventListener("click", closeSettingsModal);

  initAccountSection();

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
  document.getElementById("toggle-result-btn").addEventListener("click", () => {
     toggleLinePrefix(window.cm, "> ");
  });
  document.getElementById("toggle-headline-btn").addEventListener("click", () => {
     toggleLinePrefix(window.cm, "# ");
  });
  document.getElementById("toggle-dash-btn").addEventListener("click", () => {
      toggleLinePrefix(window.cm, "/- ");
  });

  // On small screens the sidebar overlays the editor, so it starts collapsed
  closeMobileDrawer();
});

// Without a workspace id the workspace of the current file is preselected, if it can be edited
function showNewFileModal(workspaceId = currentFile?.workspaceId) {
  const editable = workspaces.filter(canEdit);
  const select = document.getElementById("new-file-workspace");
  select.innerHTML = "";
  editable.forEach(ws => {
    const option = document.createElement("option");
    option.value = ws.id;
    option.textContent = workspaceLabel(ws);
    select.appendChild(option);
  });
  if (editable.some(ws => ws.id === workspaceId)) select.value = workspaceId;
  document.getElementById("new-file-workspace-row").classList.toggle("hidden", editable.length < 2);

  modalOverlay.classList.remove("hidden");
  inputField.value = "";
  inputField.focus();
}

function createNewTodo(filename) {
  const workspaceId = document.getElementById("new-file-workspace").value || workspaces[0].id;
  fetch(todoUrl(workspaceId, filename), {method: "POST"})
    .then(parseJsonResponse)
    .then(async newFileDto => {
      await loadWorkspaces();
      selectFile(workspaceId, newFileDto.filename);
    })
    .catch(err => {
      console.log("Error creating new file:", err);
      showErrorModal("Failed to create new file: " + err.message);
    });
}

function showErrorModal(message) {
  errorModalMessage.textContent = message;
  errorModalOverlay.classList.remove("hidden");
}

let toastTimer = null;

// A short message at the bottom that disappears again. action: { label, run } adds a button, e.g. "Undo".
function showToast(message, action = null) {
  const toast = document.getElementById("toast");
  const button = document.getElementById("toast-action");
  document.getElementById("toast-message").textContent = message;
  button.classList.toggle("hidden", !action);
  button.textContent = action ? action.label : "";
  button.onclick = () => {
    toast.classList.add("hidden");
    action.run();
  };
  toast.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.add("hidden"), action ? 10000 : 5000);
}

// Asks before an action, on top of an open dialog. Resolves to true or false (Cancel, Escape).
// With cancel: false it is just a message with one button.
function showConfirmModal({ title, message, confirm, danger = false, cancel = true }) {
  const overlay = document.getElementById("confirm-modal-overlay");
  const okBtn = document.getElementById("confirm-modal-ok");
  const cancelBtn = document.getElementById("confirm-modal-cancel");
  document.getElementById("confirm-modal-title").textContent = title;
  document.getElementById("confirm-modal-message").textContent = message;
  okBtn.textContent = confirm;
  okBtn.className = danger ? "danger" : "primary";
  cancelBtn.classList.toggle("hidden", !cancel);
  overlay.classList.remove("hidden");
  // Enter must not delete anything by accident
  (danger ? cancelBtn : okBtn).focus();

  return new Promise(resolve => {
    const finish = result => {
      okBtn.onclick = cancelBtn.onclick = null;
      document.removeEventListener("keydown", onKeyDown, true);
      overlay.classList.add("hidden");
      resolve(result);
    };
    // runs before the listener that closes all dialogs, so the dialog below stays open
    const onKeyDown = event => {
      if (event.key !== "Escape") return;
      event.stopImmediatePropagation();
      finish(false);
    };
    okBtn.onclick = () => finish(true);
    cancelBtn.onclick = () => finish(false);
    document.addEventListener("keydown", onKeyDown, true);
  });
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
  showAccountStatus("", "");
  const showToolbar = localStorage.getItem("showTouchButtons") === "true";
  document.getElementById("touch-toolbar-toggle").checked = showToolbar;

  // Fetch version info
  fetch("/api/v1/version")
    .then(res => res.json())
    .then(data => {
      document.getElementById("app-version").textContent = data.version || "Unknown";
    })
    .catch(err => {
      console.error("Failed to load version:", err);
      document.getElementById("app-version").textContent = "Error";
    });
}

// --- account (auth mode "users") ---

function initAccountSection() {
  document.getElementById("logout-button").addEventListener("click", () => logout("/auth/logout"));
  document.getElementById("logout-all-button").addEventListener("click", async () => {
    if (await showConfirmModal({ title: "Log out everywhere?", message: "You are logged out on all devices, including this one.", confirm: "Log out" })) {
      logout("/auth/logout-all");
    }
  });

  document.getElementById("change-name-form").addEventListener("submit", async event => {
    event.preventDefault();
    const res = await postAccountRequest("/auth/change-name", Object.fromEntries(new FormData(event.target)));
    if (res.ok) {
      currentUser = await res.json();
      showAccount(currentUser);
      showAccountStatus("Your name was changed.", "success");
      loadWorkspaces(); // the member lists show the name, too
    } else {
      showAccountStatus(await errorMessageOf(res), "error");
    }
  });

  document.getElementById("change-password-form").addEventListener("submit", async event => {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(event.target));
    if (values.newPassword !== values.newPasswordRepeat) {
      showAccountStatus("The new passwords don't match.", "error");
      return;
    }
    const res = await postAccountRequest("/auth/change-password", {
      currentPassword: values.currentPassword,
      newPassword: values.newPassword
    });
    if (res.ok) {
      await showConfirmModal({ title: "Password changed", message: "Please log in again with your new password.", confirm: "OK", cancel: false });
      location.href = "/login.html";
    } else {
      showAccountStatus(await errorMessageOf(res), "error");
    }
  });

  document.getElementById("delete-account-form").addEventListener("submit", async event => {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(event.target));
    if (!await showConfirmModal({
      title: "Delete account?", message: "Your account and all your todo files are deleted. This can't be undone.",
      confirm: "Delete my account", danger: true
    })) {
      return;
    }
    const res = await postAccountRequest("/auth/delete-account", { password: values.password });
    if (res.ok) {
      location.href = "/login.html";
    } else {
      showAccountStatus(await errorMessageOf(res), "error");
    }
  });

  document.getElementById("session-expired-login-btn").addEventListener("click", () => {
    window.open("/login.html?then=close", "_blank");
  });
  document.getElementById("session-expired-close-btn").addEventListener("click", () => {
    document.getElementById("session-expired-modal-overlay").classList.add("hidden");
  });
}

// Shows who is logged in (called once the auth status is known)
function showAccount(user) {
  document.getElementById("account-section").classList.remove("hidden");
  document.getElementById("account-name").textContent = user.displayName;
  document.getElementById("account-email").textContent = user.email;
  document.querySelector('#change-name-form input[name="displayName"]').value = user.displayName;
  document.querySelector('#change-password-form input[name="email"]').value = user.email;
}

async function logout(path) {
  // save what was typed last before the session ends
  await flushSaves();
  await fetch(path, { method: "POST" });
  location.href = "/login.html";
}

function postAccountRequest(path, body) {
  showAccountStatus("", "");
  return fetch(path, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body)
  });
}

async function errorMessageOf(res) {
  if (res.status === 429) return "Too many attempts - please wait a few minutes.";
  try {
    return (await res.json()).errorMessage || "Something went wrong.";
  } catch {
    return "Something went wrong.";
  }
}

function showAccountStatus(text, type) {
  const statusEl = document.getElementById("account-status");
  statusEl.textContent = text;
  statusEl.className = `auth-status ${type}`;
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

// On small screens the sidebar is a drawer over the editor, so it closes once a file was chosen
function closeMobileDrawer() {
  if (window.matchMedia("(max-width: 768px)").matches) {
    collapseSidebar();
  }
}

function expandSidebar() {
  const sidebar = document.getElementById("file-list-wrapper");
  const expandButton = document.getElementById("expand-sidebar-button");

  sidebar.classList.remove("collapsed");
  expandButton.classList.add("hidden");
}

