// Logic of the login, registration, verification and password reset pages.
// Each page sets <body data-page="...">; the matching init function runs on load.

const messageEl = document.getElementById("message");
const params = new URLSearchParams(location.search);

function showMessage(text, type = "info") {
  messageEl.textContent = text;
  messageEl.className = `auth-message ${type}`;
}

function hideMessage() {
  messageEl.className = "auth-message hidden";
}

function show(id, visible = true) {
  document.getElementById(id).classList.toggle("hidden", !visible);
}

async function postJson(path, body) {
  const res = await fetch(path, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body)
  });
  let data = {};
  try {
    data = await res.json();
  } catch {
    // empty body
  }
  return { ok: res.ok, status: res.status, data };
}

function errorText(result) {
  if (result.status === 429) {
    return "Too many attempts. Please wait a few minutes and try again.";
  }
  return result.data.errorMessage || "Something went wrong. Please try again.";
}

// Runs a form submit: disables the button meanwhile and shows network errors
function onSubmit(formId, handler) {
  const form = document.getElementById(formId);
  form.addEventListener("submit", async event => {
    event.preventDefault();
    const button = form.querySelector("button[type=submit]");
    button.disabled = true;
    try {
      await handler(Object.fromEntries(new FormData(form)), form);
    } catch (err) {
      console.error(err);
      showMessage("The server can't be reached. Please check your connection.", "error");
    } finally {
      button.disabled = false;
    }
  });
}

function hideAllForms() {
  document.querySelectorAll("form").forEach(form => form.classList.add("hidden"));
}

// --- pages ---

function initLogin(status) {
  if (status.user) {
    location.replace("/");
    return;
  }
  show("register-link", status.registrationOpen);

  if (params.has("expired")) {
    showMessage("Your session has expired. Please log in again.");
  }

  let lastEmail = "";

  onSubmit("login-form", async values => {
    lastEmail = values.email;
    hideMessage();
    show("resend-form", false);

    const result = await postJson("/auth/login", { email: values.email, password: values.password });
    if (result.ok) {
      if (params.get("then") === "close") {
        // opened from the editor in a new tab, so the editor keeps its unsaved changes
        hideAllForms();
        showMessage("You are logged in again. Close this tab and continue in the editor - your changes are saved with the next edit.", "success");
      } else {
        location.replace("/");
      }
      return;
    }

    showMessage(errorText(result), "error");
    if (result.status === 403) {
      show("resend-form");
    }
  });

  onSubmit("resend-form", async () => {
    const result = await postJson("/auth/resend-verification", { email: lastEmail });
    showMessage(result.ok ? result.data.message : errorText(result), result.ok ? "success" : "error");
    show("resend-form", false);
  });
}

function initRegister(status) {
  if (status.user) {
    location.replace("/");
    return;
  }
  if (!status.registrationOpen) {
    hideAllForms();
    showMessage("Registration is disabled on this server. Ask the admin for an account.", "info");
    return;
  }

  onSubmit("register-form", async (values, form) => {
    if (values.password !== values.passwordRepeat) {
      showMessage("The passwords don't match.", "error");
      return;
    }
    const result = await postJson("/auth/register", {
      email: values.email,
      displayName: values.displayName,
      password: values.password
    });
    if (result.ok) {
      form.classList.add("hidden");
      showMessage(`${result.data.message} The link was sent to ${values.email}.`, "success");
    } else {
      showMessage(errorText(result), "error");
    }
  });
}

async function initVerify() {
  const token = params.get("token");
  if (!token) {
    showMessage("This link is incomplete. Request a new one below.", "error");
    show("resend-form");
  } else {
    showMessage("Confirming your email address...");
    const result = await postJson("/auth/verify", { token });
    if (result.ok) {
      showMessage(result.data.message, "success");
    } else {
      showMessage(`${errorText(result)} Request a new link below.`, "error");
      show("resend-form");
    }
  }

  onSubmit("resend-form", async (values, form) => {
    const result = await postJson("/auth/resend-verification", { email: values.email });
    if (result.ok) {
      form.classList.add("hidden");
      showMessage(result.data.message, "success");
    } else {
      showMessage(errorText(result), "error");
    }
  });
}

function initResetPassword() {
  const token = params.get("token");
  show(token ? "reset-form" : "forgot-form");

  onSubmit("forgot-form", async (values, form) => {
    const result = await postJson("/auth/forgot-password", { email: values.email });
    if (result.ok) {
      form.classList.add("hidden");
      showMessage(result.data.message, "success");
    } else {
      showMessage(errorText(result), "error");
    }
  });

  onSubmit("reset-form", async (values, form) => {
    if (values.password !== values.passwordRepeat) {
      showMessage("The passwords don't match.", "error");
      return;
    }
    const result = await postJson("/auth/reset-password", { token, password: values.password });
    if (result.ok) {
      form.classList.add("hidden");
      showMessage(result.data.message, "success");
    } else {
      showMessage(`${errorText(result)} You can request a new link on the login page.`, "error");
    }
  });
}

// --- start ---

(async () => {
  let status;
  try {
    status = await (await fetch("/auth/status")).json();
  } catch {
    showMessage("The server can't be reached. Please try again later.", "error");
    hideAllForms();
    return;
  }

  if (status.authMode !== "users") {
    hideAllForms();
    showMessage("This server doesn't use accounts - no login needed.", "info");
    document.querySelector(".auth-links").innerHTML = '<a href="/">Open the TODO editor</a>';
    return;
  }

  const page = document.body.dataset.page;
  if (page === "login") initLogin(status);
  else if (page === "register") initRegister(status);
  else if (page === "verify") initVerify();
  else if (page === "reset-password") initResetPassword();
})();
