"use strict";
// Names, subjects and addresses from emails go on screen with textContent only.
// HTML from emails arrives already cleaned by the engine and is shown in a frame that cannot run scripts.

const ALL = "__all__", PAGE = 100;
const NAMES = { Inbox: "Inbox", Sent: "Sent Items", Drafts: "Drafts", Junk: "Junk Email", Trash: "Deleted Items", Archive: "Archive" };
const FOLDER_ICONS = { Inbox: "inbox", Sent: "send", Drafts: "compose", Junk: "junk", Trash: "trash", Archive: "archive" };
const COLOURS = ["#0f6cbd", "#8764b8", "#038387", "#ca5010", "#498205", "#c239b3", "#8e562e", "#4f6bed"];
const ACCENTS = ["#0f6cbd", "#0b6a0b", "#8764b8", "#c50f1f", "#ca5010", "#394146"];
const PATHS = {
  pen: "M3 21h18M5 17l1-4L16 3l4 4L10 17z",
  phone: "M8 3h8a1 1 0 011 1v16a1 1 0 01-1 1H8a1 1 0 01-1-1V4a1 1 0 011-1zM11 18h2",
  paneRight: "M4 5h16v14H4zM14 5v14",
  paneBottom: "M4 5h16v14H4zM4 13h16",
  paneOff: "M4 5h16v14H4z",
  moon: "M20 14a8 8 0 11-10-10 6 6 0 0010 10z",
  bell: "M6 16v-5a6 6 0 0112 0v5l2 2H4zM10 21h4",
  lock: "M6 11h12v9H6zM9 11V8a3 3 0 016 0v3",
  chevron: "M6 15l6-6 6 6",
  shield: "M12 3l8 3v6c0 5-3.500 8-8 9-4.500-1-8-4-8-9V6zM12 8v5M12 16h.010",
  winMin: "M6 12h12",
  winMax: "M7 7h10v10H7z",
  winRestore: "M7 9h8v8H7zM9 9V7h8v8h-2",
  winClose: "M7 7l10 10M17 7L7 17",
  logo: "M3 7l9 6 9-6M4 5h16a1 1 0 011 1v12a1 1 0 01-1 1H4a1 1 0 01-1-1V6a1 1 0 011-1z",
  mail: "M3 7l9 6 9-6M4 5h16a1 1 0 011 1v12a1 1 0 01-1 1H4a1 1 0 01-1-1V6a1 1 0 011-1z",
  unread: "M3 10l9-6 9 6v9a1 1 0 01-1 1H4a1 1 0 01-1-1zM3 10l9 6 9-6",
  search: "M11 4a7 7 0 100 14 7 7 0 000-14zM16 16l5 5",
  gear: "M12 9a3 3 0 100 6 3 3 0 000-6zM19 12l2-1-2-4-2 1-2-1-1-3h-4l-1 3-2 1-2-1-2 4 2 1v2l-2 1 2 4 2-1 2 1 1 3h4l1-3 2-1 2 1 2-4-2-1z",
  userPlus: "M9 4a4 4 0 100 8 4 4 0 000-8zM2 20c0-4 3-6 7-6s7 2 7 6M19 8v6M16 11h6",
  compose: "M4 20h4L19 9l-4-4L4 16zM14 6l4 4",
  trash: "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6",
  archive: "M3 4h18v4H3zM5 8v12h14V8M10 12h4",
  junk: "M12 3a9 9 0 100 18 9 9 0 000-18zM6 6l12 12",
  folder: "M3 6h6l2 3h10v10H3z",
  folderPlus: "M3 6h6l2 3h10v10H3zM12 12v5M9.5 14.5h5",
  inbox: "M3 13l3-8h12l3 8v6H3zM3 13h5l1 3h6l1-3h5",
  send: "M3 11l18-8-7 18-3-7zM11 14l10-11",
  reply: "M9 6l-6 6 6 6M3 12h11c4 0 7 2 7 7",
  replyAll: "M7 6l-6 6 6 6M13 6l-6 6 6 6M7 12h9c3 0 6 2 6 7",
  forward: "M15 6l6 6-6 6M21 12H10c-4 0-7 2-7 7",
  flag: "M5 21V4h13l-3 4 3 4H5",
  sync: "M20 11a8 8 0 00-14-4L4 9M4 4v5h5M4 13a8 8 0 0014 4l2-2M20 20v-5h-5",
  plus: "M12 5v14M5 12h14",
  clip: "M20 11l-8 8a5 5 0 01-7-7l9-9a3 3 0 015 5l-9 9a1 1 0 01-2-2l8-8",
  image: "M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M15 9h.01",
  bullets: "M9 6h11M9 12h11M9 18h11M4 6h.01M4 12h.01M4 18h.01",
  numbers: "M10 6h10M10 12h10M10 18h10M4 4l2-1v6M3 15c0-2 4-2 3 0l-3 4h4",
  alignLeft: "M4 6h16M4 10h10M4 14h16M4 18h10",
  alignCentre: "M4 6h16M7 10h10M4 14h16M7 18h10",
  alignRight: "M4 6h16M10 10h10M4 14h16M10 18h10",
  link: "M10 14a4 4 0 006 0l3-3a4 4 0 00-6-6l-1 1M14 10a4 4 0 00-6 0l-3 3a4 4 0 006 6l1-1",
  clear: "M6 5h13M12 5l-3 14M4 4l16 16",
  menu: "M4 6h16M4 12h16M4 18h16",
  calendar: "M4 6h16v14H4zM4 10h16M8 3v5M16 3v5",
  people: "M9 5a3.5 3.5 0 100 7 3.5 3.5 0 000-7zM3 20c0-3.5 2.5-5.5 6-5.5s6 2 6 5.5M16 5.5a3 3 0 010 6M18 15c2 .6 3 2.3 3 5",
  spark: "M12 3l2 7 7 2-7 2-2 7-2-7-7-2 7-2z",
  star: "M12 3l2.8 5.7 6.2.9-4.5 4.4 1.1 6.2-5.6-3-5.6 3 1.1-6.2L3 9.6l6.2-.9z",
};

const S = {
  accounts: [], providers: [], settings: {}, folders: {}, unread: {}, open: {}, account: ALL, folder: "Inbox",
  query: "", limit: PAGE, rows: [], total: 0, current: null, gone: new Set(), selected: new Set(), draft: null, filter: "all",
  request: 0, signedIn: false, view: "mail", contacts: [],
};
const $ = (id) => document.getElementById(id);

function el(tag, props = {}, ...children) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children.filter((c) => c !== null && c !== undefined && c !== false));
  return node;
}

function icon(name) {
  const ns = "http://www.w3.org/2000/svg", svg = document.createElementNS(ns, "svg"), path = document.createElementNS(ns, "path");
  svg.setAttribute("viewBox", "0 0 24 24");
  path.setAttribute("d", PATHS[name]);
  svg.append(path);
  return svg;
}

const btn = (text, onclick, { name, className = "", title = "" } = {}) =>
  el("button", { type: "button", className, onclick, title: title || text }, name ? icon(name) : null, text || null);

async function api(name, ...args) {
  const reply = await window.pywebview.api.call(name, args);
  if (reply.ok) return reply.data;
  const error = new Error(reply.error);
  error.login = reply.login;
  throw error;
}

let toastTimer;
function toast(text) {
  $("toast").textContent = text;
  $("toast").hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => ($("toast").hidden = true), 7000);
}

function fail(error) {
  if (error.login) return askPassword(error.login);
  toast(error.message);
}

const accountOf = (address) => S.accounts.find((a) => a.address === address);

// ---------- dialogs ----------

// Shows a form; resolves true when OK is pressed, false when cancelled.
function modal(title, content, { ok = "OK", cancel = "Cancel", wide = false } = {}) {
  const box = $("dialog");
  if (box.open) return Promise.resolve(false);
  box.className = wide ? "wide" : "";
  return new Promise((done) => {
    let answer = false;
    const form = el("form", {}, el("h3", { textContent: title }), ...content,
      el("div", { className: "actions" },
        cancel ? btn(cancel, () => box.close(), { className: "ghost" }) : null,
        el("button", { type: "submit", className: "primary", textContent: ok })));
    form.onsubmit = (event) => { event.preventDefault(); answer = true; box.close(); };
    box.addEventListener("close", () => done(answer), { once: true });
    box.replaceChildren(form, windowStrip());
    box.showModal();
  });
}

// A dialog covers the blue bar, so it brings its own strip to move and close the window by.
function windowStrip() {
  const button = (title, name, run) => btn("", () => run().catch(fail), { name, title });
  return el("div", { className: "dragStrip" }, el("span", { className: "dragButtons" },
    button("Minimise", "winMin", () => windowButton("minimise")),
    button("Maximise or restore", "winMax", () => windowButton($("maximise").dataset.window)),
    button("Close", "winClose", () => windowButton("close"))));
}

const formRow = (label, input) => [el("label", { textContent: label }), input];
const input = (props) => el("input", props);
const select = (options, value, onchange) => {
  const node = el("select", { onchange }, ...options.map(([v, text]) => el("option", { value: v, textContent: text })));
  node.value = value;
  return node;
};

async function askPassword(address) {
  const account = accountOf(address);
  const shared = !account || (!account.added && !S.signedIn);
  const password = input({ type: "password", id: "dialogPassword", required: true, placeholder: "Password" });
  const ok = await modal("Sign in", [el("p", { textContent: shared ? "Type the shared password of the listed mailboxes." : `The password was refused for ${address}. Type the password for this account.` }),
    el("div", { className: "form" }, ...formRow("Password", password))]);
  if (!ok) return;
  try {
    await api("set_password", shared ? "*" : address, password.value);
    await loadState();
    refresh();
  } catch (error) { fail(error); }
}

// The usual servers of well-known domains, filled in so that nothing has to be looked up.
const KNOWN_SERVERS = {
  gmail: ["imap.gmail.com", 993, "ssl", "smtp.gmail.com", 465, "ssl"],
  yahoo: ["imap.mail.yahoo.com", 993, "ssl", "smtp.mail.yahoo.com", 465, "ssl"],
  icloud: ["imap.mail.me.com", 993, "ssl", "smtp.mail.me.com", 587, "starttls"],
  purelymail: ["imap.purelymail.com", 993, "ssl", "smtp.purelymail.com", 465, "ssl"],
  hostinger: ["imap.hostinger.com", 993, "ssl", "smtp.hostinger.com", 465, "ssl"],
  outlook: ["outlook.office365.com", 993, "ssl", "smtp.office365.com", 587, "starttls"],
};
const PASSWORD_NOTES = {
  gmail: "Gmail needs an app password, not your normal password (2-Step Verification must be on).",
  yahoo: "Yahoo needs an app password, not your normal password.",
  icloud: "iCloud needs an app-specific password, not your normal password.",
  outlook: "Microsoft no longer accepts passwords over IMAP for most accounts, so signing in will probably be refused.",
};

// One IMAP form: the servers are found from the address and can always be typed by hand.
function addAccount() {
  const box = $("dialog");
  if (box.open) return Promise.resolve();
  let busy = false, closed = false, filled = "", looked = "", looking = null, timer = 0;
  const field = (label, node, className = "") => el("label", { className: `wField ${className}` }, el("span", { textContent: label }), node);
  const address = input({ type: "email", id: "newAddress", placeholder: "you@example.com", autocomplete: "off" });
  const password = input({ type: "password", id: "newPassword" });
  const reveal = btn("Show", () => {
    password.type = password.type === "password" ? "text" : "password";
    reveal.lastChild.textContent = password.type === "password" ? "Show" : "Hide";
  }, { className: "reveal" });
  const name = input({ placeholder: "As people should see it" });
  const server = (port) => [input({ placeholder: "server name" }), input({ value: port, type: "number" })];
  const [imapHost, imapPort] = server(993), [smtpHost, smtpPort] = server(465);
  const modes = [["ssl", "SSL/TLS"], ["starttls", "STARTTLS"]];
  const imapSecurity = select(modes, "ssl"), smtpSecurity = select(modes, "ssl"), username = input({ placeholder: "Leave empty to use the address" });
  const settings = [imapHost, imapPort, imapSecurity, smtpHost, smtpPort, smtpSecurity];
  const current = () => settings.map((node) => node.value).join("|");
  const note = el("p", { className: "small", hidden: true });
  const lookup = el("p", { className: "small lookup", role: "status", hidden: true });
  const tell = (text, kind = "") => { lookup.textContent = text; lookup.className = `small lookup ${kind}`; lookup.hidden = !text; };
  const problem = el("div", { className: "wError", role: "alert", hidden: true });
  const say = (text) => { problem.textContent = text; problem.hidden = !text; };
  const next = el("button", { type: "submit", className: "primary wNext", textContent: "Sign in" });
  const serverName = el("summary", { textContent: "Server settings (manual)" });
  const serverBox = el("details", { className: "serverBox", open: false }, serverName,
    el("div", { className: "servers" },
      el("h4", { textContent: "Incoming mail (IMAP)" }), field("Server", imapHost), field("Port", imapPort), field("Security", imapSecurity),
      el("h4", { textContent: "Outgoing mail (SMTP)" }), field("Server", smtpHost), field("Port", smtpPort), field("Security", smtpSecurity),
      field("User name", username, "all")));
  const form = el("form", { noValidate: true, className: "wizard" },
    el("div", { className: "wStep" },
      el("div", { className: "hero" }, el("span", { className: "heroIcon" }, icon("mail")), el("h3", { textContent: "Add your email account" }),
        el("p", { textContent: "Server settings are found from your address." })),
      field("Email address", address),
      lookup,
      el("label", { className: "wField" }, el("span", { textContent: "Password" }), el("div", { className: "withButton" }, password, reveal)),
      note, field("Your name", name),
      serverBox),
    problem,
    el("div", { className: "actions" },
      el("span", { className: "safe" }, icon("lock"), el("span", { textContent: "Encrypted connection. Your password stays encrypted on this PC." })),
      btn("Cancel", () => box.close(), { className: "ghost" }), next));

  const domainOf = () => (address.value.trim().split("@")[1] || "").toLowerCase();
  const known = () => S.domains[domainOf()];
  // servers typed by hand are never overwritten
  const untouched = () => (filled ? current() === filled : !imapHost.value && !smtpHost.value);
  const fill = (values, source) => {
    settings.forEach((node, i) => { node.value = values[i]; });
    filled = current();
    serverBox.open = false;
    serverName.textContent = `Server settings (${values[0]})`;
    tell(`✓ Settings found: ${source}.`, "ok");
  };
  const clear = () => {
    if (!filled || current() !== filled) return;
    for (const node of [imapHost, smtpHost]) node.value = "";
    filled = "";
    serverName.textContent = "Server settings (manual)";
  };
  // well-known providers need no lookup; others are looked up by their domain alone
  const detect = () => {
    clearTimeout(timer);
    const domain = domainOf();
    if (!/^[^@\s]+@[^@\s]+\.[a-z]{2,}$/i.test(address.value.trim())) return Promise.resolve();
    if (domain === looked) return looking || Promise.resolve();
    looked = domain;
    const key = known();
    if (KNOWN_SERVERS[key]) {
      if (untouched()) fill(KNOWN_SERVERS[key], "well-known provider");
      return (looking = null) || Promise.resolve();
    }
    tell("Looking for the server settings…");
    return (looking = api("discover", address.value.trim()).then((found) => {
      if (domain !== looked || !untouched()) return tell("");
      if (!found) {
        serverBox.open = true;
        return tell("Settings were not found automatically. Type them below; your provider lists them in its help pages.", "warn");
      }
      fill([found.imapHost, found.imapPort, found.imapSecurity, found.smtpHost, found.smtpPort, found.smtpSecurity], found.source);
      if (found.username && !username.value) username.value = found.username;
    }).catch(() => {
      if (domain !== looked) return;
      serverBox.open = true;
      tell("Could not look up the settings. Type them below.", "warn");
    }).finally(() => { looking = null; }));
  };
  address.oninput = () => {
    say("");
    note.textContent = PASSWORD_NOTES[known()] || "";
    note.hidden = !note.textContent;
    if (domainOf() !== looked) { looked = ""; clear(); tell(""); }
    clearTimeout(timer);
    if (KNOWN_SERVERS[known()]) detect();
    else timer = setTimeout(detect, 900);
  };
  address.onblur = detect;

  const finished = (added) => {
    form.replaceChildren(el("div", { className: "hero done" }, el("span", { className: "heroIcon ok" }, "✓"),
      el("h3", { textContent: "You're all set" }), el("p", { textContent: `${added} is ready. Your mail is being fetched.` })),
      el("div", { className: "actions" }, btn("Add another", () => { box.close(); addAccount(); }, { className: "ghost" }),
        el("button", { type: "button", className: "primary", id: "openInbox", textContent: "Open inbox", onclick: () => box.close() })));
  };

  const wait = (text) => {
    busy = Boolean(text);
    next.disabled = busy;
    next.classList.toggle("waiting", busy);
    next.textContent = text || "Sign in";
  };

  form.onsubmit = async (event) => {
    event.preventDefault();
    if (busy) return;
    say("");
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(address.value.trim())) return say("Type your full email address.");
    if (!password.value) return say("Type the password.");
    if (!(imapHost.value.trim() && smtpHost.value.trim())) {
      wait("Finding settings…");
      await detect();
      wait("");
      if (!(imapHost.value.trim() && smtpHost.value.trim())) { serverBox.open = true; return say("Enter both server names."); }
    }
    // a well-known provider is named as such only while its usual servers are kept
    const key = known();
    const usual = KNOWN_SERVERS[key] && current() === KNOWN_SERVERS[key].join("|") && !username.value.trim();
    const provider = usual && key !== "outlook" ? key : "custom";
    wait("Signing in…");
    const added = address.value.trim().toLowerCase();
    try {
      await api("add_account", { address: address.value, name: name.value, provider, imapHost: imapHost.value, imapPort: imapPort.value,
        imapSecurity: imapSecurity.value, smtpHost: smtpHost.value, smtpPort: smtpPort.value, smtpSecurity: smtpSecurity.value,
        username: username.value }, password.value);
      await loadState();
      if (!closed) finished(added);
      else toast("Account added.");
      await choose(added, "Inbox");
      countUnread();
    } catch (error) {
      say(error.message);               // the form stays filled in so it can be corrected
      serverBox.open = serverBox.open || !KNOWN_SERVERS[key];
    } finally {
      wait("");
    }
  };

  box.className = "wide account";
  box.replaceChildren(form, windowStrip());
  box.showModal();
  address.focus();
  return new Promise((done) => {
    const ended = () => {
      if (box.open && form.isConnected) return;       // a late event from a window closed just before
      box.removeEventListener("close", ended);
      clearTimeout(timer);
      closed = true;
      done();
    };
    box.addEventListener("close", ended);
  });
}

// ---------- updates ----------

async function checkUpdates(asked = false) {
  try {
    const found = await api("update_check", asked);
    if (!found) {
      if (asked) toast(`Dona Mail ${S.version} is the latest version.`);
      return;
    }
    if (!asked && S.laterUpdate === found.version) return;
    const bar = $("update");
    const install = btn("Update now", async () => {
      install.disabled = true;
      install.textContent = "Downloading…";
      try {
        await saveDraft();
        await api("update_install");
      } catch (error) {
        install.disabled = false;
        install.textContent = "Update now";
        fail(error);
      }
    }, { className: "primary" });
    bar.replaceChildren(el("span", { textContent: `Dona Mail ${found.version} is available. You have ${S.version}.` }), install,
      btn("What's new", () => api("open_link", found.url).catch(fail), { className: "ghost" }),
      btn("Later", () => { S.laterUpdate = found.version; bar.hidden = true; }, { className: "ghost" }));
    bar.hidden = false;
  } catch (error) {
    if (asked) fail(error);             // a failed check at start is not worth a message
  }
}

// ---------- about ----------

const PROJECT = "https://github.com/ma-kahar/dona-mail";

function about() {
  const link = (label, url) => btn(label, () => api("open_link", url).catch(fail), { className: "ghost", name: "link" });
  return modal("About Dona Mail", [el("div", { className: "hero" }, el("span", { className: "heroIcon" }, icon("mail")),
    el("h3", { textContent: `Dona Mail ${S.version}` }),
    el("p", { textContent: "A private, Outlook-style email client for Windows. Free and open source under the MIT licence." })),
    el("div", { className: "bar center" }, btn("Check for updates", () => { $("dialog").close(); checkUpdates(true); }, { className: "ghost" }),
      link("Website and source", PROJECT), link("What's new", `${PROJECT}/releases`),
      link("Report a problem", `${PROJECT}/issues`))], { ok: "Close", cancel: "" });
}

// ---------- settings ----------

function applySettings() {
  const s = S.settings, root = document.documentElement;
  root.dataset.theme = s.theme;
  root.dataset.density = s.density;
  root.style.setProperty("--accent", s.accent);
  const side = document.querySelector("aside");
  side.classList.toggle("mini", s.treeCollapsed);
  side.style.width = s.treeCollapsed ? "58px" : `${s.folderWidth}px`;
  $("listPane").style.width = `${s.listWidth}px`;
  $("content").className = s.pane;
  $("ribbon").classList.toggle("simple", s.ribbonCompact);
  for (const b of document.querySelectorAll("[data-state]")) {
    const [name, value] = b.dataset.state.split(":");
    b.classList.toggle("on", String(s[name]) === value);
  }
}

async function setting(changes) {
  Object.assign(S.settings, changes);
  applySettings();
  try { await api("save_settings", changes); } catch (error) { fail(error); }
  drawTree();
  drawList();
}

// Pictures are scaled down before they are stored or sent.
function shrink(data, max, square) {
  return new Promise((done, reject) => {
    const image = new Image();
    image.onload = () => {
      const side = Math.min(image.width, image.height);
      const scale = Math.min(1, max / (square ? side : image.width));
      const canvas = el("canvas", { width: Math.round((square ? side : image.width) * scale), height: Math.round((square ? side : image.height) * scale) });
      canvas.getContext("2d").drawImage(image, square ? (image.width - side) / 2 : 0, square ? (image.height - side) / 2 : 0,
        square ? side : image.width, square ? side : image.height, 0, 0, canvas.width, canvas.height);
      done(canvas.toDataURL("image/png"));
    };
    image.onerror = () => reject(new Error("That picture could not be read."));
    image.src = data;
  });
}

// Global settings apply to the whole program; account settings to the one mailbox chosen.
const GLOBAL_PAGES = ["Layout", "Security", "Notifications", "Writing", "AI", "Phone sync", "Privacy"];
const ACCOUNT_PAGES = ["Profile", "Signatures", "Preferences"];

async function openSettings(tab = "Layout", address = null) {
  const body = el("div"), scopes = el("div", { className: "bar segment scopes" }), tabs = el("div", { className: "tabs" }), picker = el("div", { className: "form picker" });
  let chosen = address || accountOf(S.account)?.address || S.accounts[0]?.address;

  const layout = () => {
    const choice = (label, key, options) => formRow(label, select(options, String(S.settings[key]), (e) => setting({ [key]: e.target.value })));
    const check = (label, key) => formRow(label, input({ type: "checkbox", checked: S.settings[key], onchange: (e) => setting({ [key]: e.target.checked }) }));
    const colours = el("div", { className: "bar" }, ...ACCENTS.map((colour) => {
      const b = btn("", () => setting({ accent: colour }), { title: colour });
      b.style.cssText = `background:${colour};width:28px;height:28px;border-radius:50%`;
      return b;
    }));
    return [el("div", { className: "form" },
      ...choice("Theme", "theme", [["light", "Light"], ["dark", "Dark"]]),
      ...formRow("Colour", colours),
      ...choice("Reading pane", "pane", [["right", "On the right"], ["bottom", "At the bottom"], ["off", "Hidden"]]),
      ...choice("Spacing", "density", [["comfortable", "Comfortable"], ["compact", "Compact"]]),
      ...check("Preview text", "preview"),
      ...check("Show All Accounts folders", "showFavourites"),
      ...check("Check for new versions", "updates")),
    el("p", { className: "small", textContent: "Drag the gaps between the columns to change their width." })];
  };

  const save = async (changes, again = "") => {
    try {
      await api("save_profile", chosen, changes);
      await loadState();
      if (again) show(again);
    } catch (error) { fail(error); }
  };

  const profile = () => {
    const account = accountOf(chosen);
    const name = input({ value: account.name, onchange: () => save({ name: name.value }) });
    const picture = async () => {
      try {
        const data = await api("pick_image");
        if (data) await save({ photo: await shrink(data, 128, true) }, "Profile");
      } catch (error) { fail(error); }
    };
    const provider = S.providers.find((p) => p.key === account.provider)?.label || account.provider;
    return [el("div", { className: "form" },
      ...formRow("Display name", name),
      ...formRow("Picture", el("div", { className: "bar" }, avatar(account.name, account.photo),
        btn("Choose picture", picture, { className: "ghost", name: "image" }),
        account.photo ? btn("Remove", () => save({ photo: "" }, "Profile"), { className: "ghost" }) : null)),
      ...formRow("Email address", el("span", { textContent: account.address })),
      ...formRow("Provider", el("span", { textContent: provider }))),
    el("div", { className: "bar" },
      btn("Add another account", () => { $("dialog").close(); addAccount(); }, { className: "ghost", name: "userPlus" }),
      account.added ? btn("Remove this account", async () => {
        $("dialog").close();
        if (!confirm(`Remove ${account.address} from Dona Mail? Its mail stays on the server.`)) return;
        try { await api("remove_account", account.address); await loadState(); choose(ALL, "Inbox"); } catch (error) { fail(error); }
      }, { className: "ghost danger", name: "trash" }) : null)];
  };

  const preferences = () => {
    const account = accountOf(chosen);
    const same = (now) => `Same as global (${now})`;
    const onOff = (key, on, off) => select([["", same(S.settings[key] ? on.toLowerCase() : off.toLowerCase())], ["true", on], ["false", off]],
      account[key] === null || account[key] === undefined ? "" : String(account[key]),
      (e) => save({ [key]: e.target.value === "" ? null : e.target.value === "true" }));
    return [el("div", { className: "form" },
      ...formRow("New mail notifications", onOff("notify", "On", "Off")),
      ...formRow("Writing language", select([["", same(LANGUAGES.find((l) => l[0] === S.settings.lang)?.[1])], ...LANGUAGES], account.lang, (e) => save({ lang: e.target.value }))),
      ...formRow("Pictures from the internet", onOff("images", "Always load", "Do not load"))),
    el("p", { className: "small", textContent: "These apply to this account only. Change the global value under Global settings." })];
  };

  const privacy = () => [
    el("p", { textContent: "Connections to mail servers are always encrypted and the server's certificate is checked." }),
    el("p", { textContent: "On this PC, passwords, senders, subjects, message text, drafts and draft attachments are encrypted for your Windows account. Dates, folder names and account addresses are not. Files you save are not." }),
    el("p", { textContent: "Messages are not end-to-end encrypted: your mail provider can read them." }),
    el("p", { textContent: "Contacts, calendar entries and AI keys are encrypted on this PC too. Opening an attachment makes a temporary readable copy, removed when the viewer closes or at the next start." }),
    el("p", { textContent: "AI help and grammar checking send text to the service you chose, only when you press the button. Phone sync, when switched on, copies calendar entries and contacts to the mail server of the account you pick." }),
    el("div", { className: "form" }, ...formRow("Always load remote pictures", input({ type: "checkbox", checked: S.settings.images, onchange: (e) => setting({ images: e.target.checked }) }))),
    el("p", { className: "small", textContent: "Off is safer: pictures loaded from the internet can tell the sender that you opened the message." }),
    btn("Sign out of all accounts", () => { $("dialog").close(); COMMANDS.signout(); }, { className: "ghost danger" })];

  function show(name) {
    tab = name;
    const own = ACCOUNT_PAGES.includes(name);
    scopes.replaceChildren(...[["Global settings", false, "Layout"], ["Account settings", true, "Profile"]].map(([label, account, first]) =>
      btn(label, () => show(first), { className: own === account ? "on" : "" })));
    tabs.replaceChildren(...(own ? ACCOUNT_PAGES : GLOBAL_PAGES).map((page) => btn(page, () => show(page), { className: page === name ? "on" : "" })));
    picker.hidden = !own;
    picker.replaceChildren(...(own ? formRow("Account", select(S.accounts.map((a) => [a.address, `${a.name} <${a.address}>`]), chosen,
      (e) => { chosen = e.target.value; show(tab); })) : []));
    if (own && !accountOf(chosen)) return body.replaceChildren(el("p", { textContent: "No accounts yet." }));
    SIGN.account = chosen;
    const pages = { Layout: layout, Profile: profile, Signatures: () => signatureSettings(() => show("Signatures")), Preferences: preferences,
      Privacy: privacy, Security: () => securitySettings(() => show("Security")), Notifications: notificationSettings, Writing: writingSettings, AI: () => aiSettings(() => show("AI")), "Phone sync": () => syncSettings() };
    body.replaceChildren(...pages[name]().filter(Boolean));
  }
  show(tab);
  await modal("Settings", [scopes, picker, tabs, body], { ok: "Done", cancel: "", wide: true });
}

// ---------- folders ----------

const DEFAULT_FAVOURITES = ["Inbox", "Drafts", "Archive", "Sent", "Trash", "Junk"].map((label) => [ALL, label]);
const favourites = () => S.settings.favourites || DEFAULT_FAVOURITES;
const isFavourite = (account, label) => favourites().some((f) => f[0] === account && f[1] === label);

function toggleFavourite(account, label) {
  const list = favourites().filter((f) => !(f[0] === account && f[1] === label));
  if (list.length === favourites().length) list.push([account, label]);
  setting({ favourites: list }).then(drawTree);
}

function treeNode({ account, label = null, text, className = "", count, onclick, lead }) {
  const on = label !== null && S.account === account && S.folder === label;
  const node = el("button", { className: `node ${className}${on ? " on" : ""}`, title: text, onclick },
    lead, el("span", { className: "label", textContent: text }), count ? el("b", { textContent: count }) : null);
  if (label !== null) {
    node.oncontextmenu = (event) => {
      event.preventDefault();
      menu(node, [[isFavourite(account, label) ? "Remove from All Accounts" : "Add to All Accounts", () => toggleFavourite(account, label), "star"]]);
      event.stopPropagation();
    };
  }
  if (label !== null && account !== ALL && label !== "Drafts") {
    node.ondragover = (event) => { if (S.drag?.every((r) => r.account === account && r.folder !== label)) { event.preventDefault(); node.classList.add("drop"); } };
    node.ondragleave = () => node.classList.remove("drop");
    node.ondrop = (event) => { event.preventDefault(); node.classList.remove("drop"); act("move", label, S.drag); };
  }
  return node;
}

// A heading that folds its section away.
function section(id, text, extra) {
  const closed = S.settings.closed.includes(id);
  const head = el("button", { className: "node heading", title: `${closed ? "Show" : "Hide"} ${text}`,
    onclick: () => setting({ closed: closed ? S.settings.closed.filter((x) => x !== id) : [...S.settings.closed, id] }).then(drawTree) },
    el("span", { className: `chevron${closed ? "" : " open"}`, textContent: "›" }), el("span", { className: "label", textContent: text }),
    closed && extra ? el("b", { textContent: extra }) : null);
  return [head, !closed];
}

function drawTree() {
  if (S.signedIn && !S.loading && !S.selected.size) showCounts();      // the counts along the bottom follow
  const tree = $("tree");
  const total = Object.values(S.unread).reduce((a, b) => a + b, 0);
  const extra = (account) => S.folders[account] || [];
  const nameOf = (account, label) => NAMES[label] || extra(account).find((f) => f.key === label)?.name || label.slice(2);
  const [favHead, favOpen] = section("fav", "All Accounts");
  favHead.oncontextmenu = (event) => {
    event.preventDefault();
    event.stopPropagation();
    menu(favHead, [["Hide All Accounts", () => { setting({ showFavourites: false }); toast("All Accounts hidden. Show it again from the View tab or Settings."); }, "star"]]);
  };
  tree.replaceChildren(...(S.settings.showFavourites ? [favHead] : []));
  if (S.settings.showFavourites && favOpen) {
    for (const [account, label] of favourites()) {
      const owner = accountOf(account);
      if (account !== ALL && !owner) continue;
      const text = account !== ALL ? `${nameOf(account, label)} · ${owner.name}` : nameOf(account, label);
      tree.append(treeNode({ account, label, text, count: label === "Inbox" ? (account === ALL ? total : S.unread[account]) : 0,
        onclick: () => choose(account, label), lead: icon(FOLDER_ICONS[label] || "folder") }));
    }
  }
  for (const account of S.accounts) {
    const open = S.open[account.address] ?? account.address === S.account;
    const head = treeNode({ account: account.address, text: account.address, className: "account", count: S.unread[account.address],
      onclick: () => { S.open[account.address] = !open; drawTree(); }, lead: avatar(account.name, account.photo, "mini") });
    head.oncontextmenu = (event) => {
      event.preventDefault();
      event.stopPropagation();
      menu(head, [["Account settings", () => openSettings("Profile", account.address), "gear"], ["Signature", () => openSettings("Signatures", account.address), "pen"]]);
    };
    head.prepend(el("span", { className: `chevron${open ? " open" : ""}`, textContent: "›" }));
    tree.append(head);
    if (!open) continue;
    const folders = [...Object.keys(NAMES).map((key) => ({ key, name: NAMES[key] })), ...extra(account.address)];
    for (const folder of folders) {
      tree.append(treeNode({ account: account.address, label: folder.key, text: folder.name, className: "child",
        count: folder.key === "Inbox" ? S.unread[account.address] : 0, onclick: () => choose(account.address, folder.key),
        lead: icon(FOLDER_ICONS[folder.key] || "folder") }));
    }
  }
}

const folderName = (key) => NAMES[key] || (S.folders[S.account] || []).find((f) => f.key === key)?.name || key.slice(2);

async function choose(account, label) {
  await saveDraft();
  showView("mail");
  Object.assign(S, { account, folder: label, query: "", limit: PAGE, current: null, draft: null, rows: [], total: 0 });
  S.selected.clear();
  $("search").value = "";
  $("list").scrollTop = 0;
  if (account !== ALL) S.open[account] = true;
  drawTree();
  drawReader();
  load();
}

// ---------- message list ----------

const person = (value) => {
  const match = /^\s*"?([^"<]*)"?\s*<([^>]*)>/.exec(value || "");
  const name = match ? (match[1].trim() || match[2]) : (value || "").trim();
  return { name: name || "(unknown)", address: match ? match[2] : name };
};

function avatar(name, photo, size = "") {
  if (photo) return el("img", { className: `avatar ${size}`, src: photo, alt: "" });
  const words = name.split("@")[0].match(/[\p{L}\p{N}]+/gu) || ["?"];
  const text = (words[0][0] + (words.length > 1 ? words[words.length - 1][0] : "")).toUpperCase();
  const circle = el("div", { className: `avatar ${size}`, textContent: text });
  circle.style.background = COLOURS[[...name].reduce((a, c) => a + c.codePointAt(0), 0) % COLOURS.length];
  return circle;
}

// Your own accounts show their chosen picture.
const face = (who) => avatar(who.name, accountOf((who.address || "").toLowerCase())?.photo);

function when(seconds) {
  if (!seconds) return "";
  const date = new Date(seconds * 1000), now = new Date();
  if (date.toDateString() === now.toDateString()) return date.toLocaleTimeString("en-GB", { hour: "2-digit", minute: "2-digit" });
  return date.toLocaleDateString("en-GB", date.getFullYear() === now.getFullYear()
    ? { day: "numeric", month: "short" } : { day: "2-digit", month: "2-digit", year: "numeric" });
}

function period(seconds) {
  const today = new Date().setHours(0, 0, 0, 0), time = seconds * 1000, day = 86400000;
  if (time >= today) return "Today";
  if (time >= today - day) return "Yesterday";
  if (time >= today - 6 * day) return "This week";
  return "Older";
}

const key = (row) => row && (row.draftId || `${row.account}|${row.folder}|${row.uid}`);

function visibleRows() {
  return S.rows.filter((r) => key(r) === key(S.current)
    || (S.filter === "unread" ? !r.seen : S.filter === "flagged" ? r.flagged : true));
}

function drawList() {
  $("title").textContent = S.query ? "Search results" : folderName(S.folder);
  const list = $("list"), top = list.scrollTop, rows = visibleRows();
  list.replaceChildren();
  let last = "";
  for (const row of rows) {
    const who = person(["Sent", "Drafts"].includes(S.folder) ? row.recipient : row.sender);
    const group = period(row.date);
    if (group !== last) list.append(el("div", { className: "group", textContent: (last = group) }));
    const preview = [S.account === ALL ? row.name : "", S.settings.preview ? row.preview : ""].filter(Boolean).join("  ·  ");
    const quick = (name, title, action) => btn("", (event) => { event.stopPropagation(); act(action, null, [row]); }, { name, title });
    const node = el("div", {
      className: `row${row.seen ? "" : " unread"}${S.selected.has(key(row)) || key(row) === key(S.current) ? " on" : ""}`,
      role: "option", draggable: !row.draftId, onclick: (event) => pick(row, event),
    }, face(who), el("div", { className: "who", textContent: row.draftId ? `Draft · ${who.name}` : who.name }),
    el("div", { className: "marks" }, riskTag(row), row.flagged ? icon("flag") : null),
    el("div", { className: "subject", textContent: row.subject }),
    el("div", { className: "when", textContent: when(row.date) }),
    el("div", { className: "preview", textContent: preview }),
    row.draftId ? null : el("div", { className: "quick" }, quick("unread", "Read or unread", row.seen ? "unread" : "read"),
      quick("flag", "Flag", row.flagged ? "unflag" : "flag"), quick("trash", "Delete", "delete")));
    node.ondragstart = (event) => {
      S.drag = S.selected.has(key(row)) ? selection() : [row];
      event.dataTransfer.setData("text/plain", row.subject);
    };
    list.append(node);
  }
  if (!rows.length) list.append(el("div", { className: "empty" }, icon("inbox"), S.loading ? "Loading…" : S.accounts.length ? "Nothing to show" : "Add an account to start"));
  if (!S.query && S.total > S.limit) list.append(btn("Load older messages", () => { S.limit += PAGE; load(); }, { className: "more" }));
  list.scrollTop = top;
}

function draftRow(draft) {
  const account = accountOf(draft.account);
  return { draftId: draft.id, draft, account: draft.account, name: account ? account.name : draft.account,
    recipient: draft.to || "(no recipient)", sender: "", subject: draft.subject || "(no subject)",
    preview: draft.preview, date: draft.updated, seen: true };
}

// Shows what is cached at once, then asks the server and shows what changed.
async function load(quiet = false) {
  const request = ++S.request, args = [S.account, S.folder, S.limit, S.query];
  if (!S.signedIn) return drawList();
  const show = async (result) => {
    // a list asked for before a delete finished must not bring the message back
    let rows = result.rows.filter((r) => !S.gone.has(key(r)));
    if (S.folder === "Drafts" && !S.query) rows = [...(await api("drafts", S.account)).map(draftRow), ...rows];
    if (request !== S.request) return false;
    S.rows = rows;
    S.total = result.total;
    drawList();
    return true;
  };
  try {
    if (!quiet) {
      S.loading = true;
      $("status").textContent = "Updating…";
      await show(await api("list", ...args, false));
    }
    const result = await api("list", ...args, true);
    S.loading = false;
    if (!(await show(result))) return;
    showCounts();
    $("banner").textContent = result.errors.join("  ");
    $("banner").hidden = !result.errors.length;
    S.folders = await api("folders");
    drawTree();
    loadContacts();
    if (result.login && !quiet) askPassword(result.login);
  } catch (error) {
    S.loading = false;
    $("status").textContent = "";
    fail(error);
  }
}

// the line along the bottom of the window
function showCounts() {
  const unread = S.folder !== "Inbox" ? S.rows.filter((r) => !r.seen).length
    : S.account === ALL ? Object.values(S.unread).reduce((a, b) => a + b, 0) : S.unread[S.account] || 0;
  $("status").textContent = `Items: ${(S.total || S.rows.length).toLocaleString("en-GB")}     Unread: ${unread}`;
}

function loadContacts() {
  api("contacts").then((all) => (S.contacts = all)).catch(() => {});
}

// Address suggestions under a field. The browser's own list did not take clicks in the app window,
// and could only fill in the first address.
function suggest(field) {
  let box = null, found = [], at = 0;
  const close = () => { box?.remove(); box = null; };
  const pick = (value) => {
    const before = field.value.replace(/[^,;]*$/, "").trim();
    field.value = `${before}${before ? " " : ""}${value}, `;
    close();
    field.dispatchEvent(new Event("input"));
    close();
    field.focus();
  };
  const mark = () => [...box.children].forEach((node, i) => node.classList.toggle("on", i === at));
  const show = () => {
    const typed = field.value.split(/[,;]/).pop().trim().toLowerCase();
    found = typed ? S.contacts.filter((c) => c.toLowerCase().includes(typed) && !field.value.includes(`${c},`)).slice(0, 8) : [];
    if (!found.length) return close();
    at = 0;
    if (!box) {
      box = el("div", { className: "suggest", popover: "manual" });
      // pressing on the list must not take the cursor out of the field, or the list closes first
      box.onmousedown = (event) => event.preventDefault();
      (field.closest("dialog") || document.body).append(box);
      box.showPopover();
    }
    box.replaceChildren(...found.map((value) => el("button", { type: "button", textContent: value, title: value, onclick: () => pick(value) })));
    const rect = field.getBoundingClientRect();
    Object.assign(box.style, { left: `${rect.left}px`, top: `${rect.bottom + 2}px`, width: `${Math.min(rect.width, 460)}px` });
    mark();
  };
  field.autocomplete = "off";
  field.addEventListener("input", show);
  field.addEventListener("blur", close);
  field.addEventListener("keydown", (event) => {
    if (!box || event.ctrlKey) return;
    const step = { ArrowDown: 1, ArrowUp: -1 }[event.key];
    if (step) { at = (at + step + found.length) % found.length; mark(); }
    else if (event.key === "Enter" || event.key === "Tab") pick(found[at]);
    else if (event.key === "Escape") close();
    else return;
    event.preventDefault();
    event.stopPropagation();
  });
}

async function countUnread() {
  try {
    S.unread = await api("unread");
    drawTree();
    if (S.signedIn) showCounts();
  } catch (error) { fail(error); }
}

function refresh() {
  load();
  countUnread();
}

// ---------- reading ----------

const selection = () => S.rows.filter((r) => S.selected.has(key(r)) && !r.draftId);

// Ctrl adds one message to the selection, Shift selects a range.
function pick(row, event) {
  if (event?.ctrlKey || event?.shiftKey) {
    if (!S.selected.size && S.current) S.selected.add(key(S.current));
    const rows = visibleRows(), from = rows.findIndex((r) => key(r) === key(S.current)), to = rows.indexOf(row);
    if (event.shiftKey && from >= 0) rows.slice(Math.min(from, to), Math.max(from, to) + 1).forEach((r) => S.selected.add(key(r)));
    else if (!S.selected.delete(key(row))) S.selected.add(key(row));
    drawList();
    $("status").textContent = `${S.selected.size} selected`;
    return;
  }
  openRow(row);
}

async function openRow(row, remote = false) {
  await saveDraft();
  S.current = row;
  S.selected.clear();
  S.draft = row.draft ? { ...row.draft } : null;
  drawList();
  $("content").classList.add("reading");
  if (S.draft) return drawReader();
  // the heading is already known from the list, so it shows before the message itself
  const waiting = setTimeout(() => {
    if (key(S.current) === key(row)) $("reader").replaceChildren(el("div", { className: "message" },
      el("h1", { textContent: row.subject }), el("p", { className: "small", textContent: person(row.sender).name }),
      el("p", { textContent: row.preview }), el("div", { className: "empty", textContent: "Loading…" })));
  }, 60);
  try {
    const message = await api("open", row.account, row.folder, row.uid, remote);
    clearTimeout(waiting);
    if (key(S.current) !== key(row)) return;
    drawReader(message);
    if (!row.seen) {
      row.seen = 1;
      drawList();
      if (row.folder === "Inbox" && S.unread?.[row.account] > 0) S.unread[row.account]--;
      drawTree();
    }
  } catch (error) {
    clearTimeout(waiting);
    if (key(S.current) !== key(row)) return;
    $("reader").replaceChildren(el("div", { className: "empty", textContent: error.message }));
    fail(error);
  }
}

// The email in a frame: no scripts, no forms, and nothing fetched unless pictures were asked for.
function mailFrame(source, remote, risky = {}) {
  const frame = el("iframe", { className: "mailframe", sandbox: "allow-same-origin" });
  const rules = `default-src 'none'; style-src 'unsafe-inline'; img-src data:${remote ? " https: http:" : ""}`;
  frame.srcdoc = `<!DOCTYPE html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="${rules}">`
    + `<style>body{margin:12px;font:14px/1.55 "Segoe UI",sans-serif;color:#242424;overflow-wrap:anywhere}img{max-width:100%;height:auto}blockquote{border-left:3px solid #ddd;margin-left:0;padding-left:12px}img[data-blocked-src]{display:none}</style>${source}`;
  frame.onload = () => {
    const doc = frame.contentDocument;
    const fit = () => (frame.style.height = `${doc.documentElement.scrollHeight + 4}px`);
    fit();
    doc.querySelectorAll("img").forEach((image) => image.addEventListener("load", fit));
    doc.addEventListener("contextmenu", (event) => { if (!doc.getSelection().toString()) event.preventDefault(); });
    doc.addEventListener("click", (event) => {
      const link = event.target.closest("a[href]");
      if (!link) return;
      event.preventDefault();
      const url = link.getAttribute("href");
      if (url.toLowerCase().startsWith("mailto:")) compose("new", { to: decodeURIComponent(url.slice(7).split("?")[0]) });
      else {
        let host = "";
        try { host = new URL(url).hostname; } catch { /* shown in full below */ }
        const warning = risky[url] ? `WARNING: ${risky[url]}\nDo not enter a password there unless you are sure.\n\n` : "";
        if (confirm(`${warning}Open this link in your web browser?${host ? `\nIt goes to: ${host}` : ""}\n\n${url.slice(0, 300)}`)) api("open_link", url).catch(fail);
      }
    });
  };
  return frame;
}

function drawReader(message) {
  const reader = $("reader");
  if (S.draft) return drawCompose();
  if (!message) {
    $("content").classList.remove("reading");
    reader.replaceChildren(el("div", { className: "empty" }, icon("mail"), "Select an item to read"));
    return;
  }
  const row = S.current, from = person(message.from);
  const lines = el("div", { className: "lines" },
    el("div", { textContent: from.address !== from.name ? `${from.name}  <${from.address}>` : from.name }),
    el("div", { className: "small", textContent: `To: ${message.to}` }),
    message.cc ? el("div", { className: "small", textContent: `Cc: ${message.cc}` }) : null,
    el("div", { className: "small", textContent: message.date ? new Date(message.date * 1000).toLocaleString("en-GB", { dateStyle: "full", timeStyle: "short" }) : "" }));
  const chips = attachmentChips(row, message.attachments);
  const notice = message.blocked ? el("div", { className: "notice" }, `${message.blocked} picture(s) from the internet were not loaded, to protect your privacy.`,
    btn("Load pictures", () => openRow(row, true), { className: "ghost" })) : null;
  const small = (name, title, mode) => btn("", () => compose(mode), { name, title });
  const sent = lines.lastChild;          // the date sits under the reply buttons, at the right
  reader.replaceChildren(el("div", { className: "message" },
    $("content").classList.contains("off") ? btn("‹ Back to list", () => { S.current = null; drawList(); drawReader(); }, { className: "ghost" }) : null,
    el("h1", { textContent: message.subject }),
    el("div", { className: "aiCard" }, el("div", { className: "aiTitle" }, icon("spark"), el("span", { textContent: "Assistant" })), aiBar(row, from)),
    securityBar(row, message.security),
    el("div", { className: "card" }, face(from), lines,
      el("div", { className: "cardEnd" }, el("div", { className: "replies" }, small("reply", "Reply", "reply"), small("replyAll", "Reply all", "replyall"), small("forward", "Forward", "forward")), sent)),
    chips, notice, mailFrame(message.html, message.remote, message.security?.links)));
}

async function act(action, target = null, chosen = null) {
  const rows = chosen || (S.selected.size ? selection() : S.current ? [S.current] : []);
  if (!rows.length) return toast("Select a message first.");
  if (rows[0].draftId) {
    if (action === "delete") discard();
    return;
  }
  if (action === "delete" && rows.some((r) => r.folder === "Trash") && !confirm("Delete permanently? This cannot be undone.")) return;
  const all = visibleRows(), at = all.findIndex((r) => key(r) === key(rows[0]));
  const moves = ["delete", "archive", "junk", "move"].includes(action);
  const done = new Set(rows.map(key));
  if (moves) {
    done.forEach((id) => S.gone.add(id));
    const reading = done.has(key(S.current));
    S.rows = S.rows.filter((r) => !done.has(key(r)));
    S.total = Math.max(0, S.total - done.size);
    S.selected.clear();
    if (reading) {
      S.current = null;
      drawReader();
      const rest = all.filter((r) => !done.has(key(r))), next = rest[Math.min(at, rest.length - 1)];
      if (next && S.settings.pane !== "off") openRow(next);
    }
  } else {
    for (const r of S.rows.filter((row) => done.has(key(row)))) {
      if (action === "read" || action === "unread") r.seen = action === "read" ? 1 : 0;
      else r.flagged = action === "flag" ? 1 : 0;
    }
  }
  drawList();
  try {
    await api("act", rows.map((r) => [r.account, r.folder, r.uid]), action, target);
  } catch (error) {
    done.forEach((id) => S.gone.delete(id));
    load(true);
    return fail(error);
  }
  countUnread();
}

function menu(anchor, entries) {
  const box = $("menu"), rect = anchor.getBoundingClientRect();
  box.replaceChildren(...entries.map(([text, run, name]) => btn(text, () => { box.hidden = true; run(); }, { name })));
  box.style.left = `${Math.min(rect.left, innerWidth - 220)}px`;
  box.style.top = `${rect.bottom + 4}px`;
  box.hidden = false;
}

// ---------- writing ----------

async function compose(mode, fill = {}) {
  const row = S.current && !S.current.draftId ? S.current : null;
  if (mode !== "new" && !row) return toast("Select a message first.");
  const account = mode === "new" ? (S.account === ALL ? row?.account || S.accounts[0]?.address : S.account) : row.account;
  if (!account) return addAccount();
  try {
    await saveDraft();
    S.draft = Object.assign(await api("compose", mode, account, row?.folder, row?.uid), fill);
    if (mode === "new") S.current = null;
    // a reply or forward is worth keeping at once; an untouched blank message is not
    if (mode !== "new") await api("save_draft", S.draft);
    $("content").classList.add("reading");
    drawList();
    drawReader();
  } catch (error) { fail(error); }
}

let saveTimer, dirty = false;

async function saveDraft() {
  clearTimeout(saveTimer);
  if (!S.draft || !dirty) return;
  dirty = false;
  const draft = S.draft;
  try {
    await api("save_draft", draft);
    const note = document.querySelector(".saved");
    if (note && S.draft === draft) note.textContent = "Draft saved";
    if (S.folder === "Drafts") load(true);
  } catch (error) {
    dirty = true;
    fail(error);
  }
}

function changed() {
  dirty = true;
  const note = document.querySelector(".saved");
  if (note) note.textContent = "";
  clearTimeout(saveTimer);
  saveTimer = setTimeout(saveDraft, 700);
}

async function discard() {
  if (!S.draft || !confirm("Discard this draft?")) return;
  const id = S.draft.id;
  clearTimeout(saveTimer);
  dirty = false;
  S.draft = S.current = null;
  try { await api("discard_draft", id); } catch (error) { fail(error); }
  drawReader();
  load(true);
}

async function send(button) {
  const draft = S.draft;
  if (!draft.subject.trim() && !confirm("Send this message without a subject?")) return;
  clearTimeout(saveTimer);
  button.disabled = true;
  button.lastChild.textContent = "Sending…";
  try {
    const warning = await api("send", draft);
    dirty = false;
    if (S.draft === draft) {
      S.draft = S.current = null;
      drawReader();
    }
    toast(warning || "Message sent.");
    load(true);
  } catch (error) {
    dirty = false;            // send() already saved the draft
    button.disabled = false;
    button.lastChild.textContent = "Send";
    fail(error);
  }
}

// The formatting bar for the message editor and the signature editor.
function editorTools(target, after) {
  const run = (command, value) => { target.focus(); document.execCommand(command, false, value); after(); };
  const tool = (text, title, command, value, style = "", name = "") => {
    const b = btn(text, () => run(command, value), { title, name });
    b.style.cssText = style;
    b.onmousedown = (event) => event.preventDefault();    // keep the text selection
    return b;
  };
  const font = select([["", "Font"], ...["Segoe UI", "Arial", "Calibri", "Georgia", "Times New Roman", "Courier New"].map((f) => [f, f])], "",
    (e) => { if (e.target.value) run("fontName", e.target.value); e.target.value = ""; });
  const size = select([["", "Size"], ["2", "Small"], ["3", "Normal"], ["5", "Large"], ["6", "Huge"]], "",
    (e) => { if (e.target.value) run("fontSize", e.target.value); e.target.value = ""; });
  const colour = (title, command) => input({ type: "color", title, value: command === "foreColor" ? "#c50f1f" : "#fff100", onchange: (e) => run(command, e.target.value) });
  return el("div", { className: "tools" }, font, size,
    tool("B", "Bold (Ctrl+B)", "bold", null, "font-weight:700"), tool("I", "Italic (Ctrl+I)", "italic", null, "font-style:italic"),
    tool("U", "Underline (Ctrl+U)", "underline", null, "text-decoration:underline"), tool("S", "Strikethrough", "strikeThrough", null, "text-decoration:line-through"),
    colour("Text colour", "foreColor"), colour("Highlight", "hiliteColor"),
    tool("", "Bulleted list", "insertUnorderedList", null, "", "bullets"), tool("", "Numbered list", "insertOrderedList", null, "", "numbers"),
    tool("⇤", "Decrease indent", "outdent"), tool("⇥", "Increase indent", "indent"),
    tool("", "Align left", "justifyLeft", null, "", "alignLeft"), tool("", "Centre", "justifyCenter", null, "", "alignCentre"),
    tool("", "Align right", "justifyRight", null, "", "alignRight"),
    btn("", async () => {
      const range = getSelection().rangeCount ? getSelection().getRangeAt(0).cloneRange() : null;
      const url = prompt("Web address for the link:", "https://");
      if (!url || !/^(https?:\/\/|mailto:)\S+$/i.test(url)) return;
      target.focus();
      if (range && target.contains(range.startContainer)) { getSelection().removeAllRanges(); getSelection().addRange(range); }
      if (getSelection().isCollapsed) run("insertHTML", el("a", { href: url, textContent: url }).outerHTML);
      else run("createLink", url);
    }, { name: "link", title: "Insert link" }),
    btn("", async () => {
      try {
        const data = await api("pick_image");
        if (data) run("insertImage", await shrink(data, 600, false));
      } catch (error) { fail(error); }
    }, { name: "image", title: "Insert picture" }),
    tool("", "Remove formatting", "removeFormat", null, "", "clear"));
}

// The message as HTML. Pictures kept inside the message are very long, so they are shown by a short name.
function codeEditor(draft) {
  const pictures = [];
  const short = () => draft.html.replace(/data:image\/[a-z]+;base64,[A-Za-z0-9+/=]+/g, (data) => `picture:${pictures.push(data)}`);
  const full = (text) => text.replace(/picture:(\d+)/g, (name, n) => pictures[n - 1] || name);
  const code = el("textarea", { id: "bodyCode", value: short(), spellcheck: false });
  code.oninput = () => { draft.html = full(code.value); changed(); };
  const file = input({ type: "file", accept: ".html,.htm,text/html", hidden: true });
  file.onchange = async () => {
    const chosen = file.files[0];
    if (!chosen) return;
    if (chosen.size > 1000000) return toast("Choose an HTML file smaller than 1 MB.");
    if (draft.html.replace(/<[^>]*>/g, "").trim() && !confirm("Replace the message with this file?")) return;
    draft.html = await chosen.text();
    changed();
    if (S.draft === draft) drawCompose();
  };
  return [el("div", { className: "bar" }, btn("Load HTML file", () => file.click(), { name: "folder", className: "ghost" }), file,
    el("span", { className: "small", textContent: "Use inline styles. Scripts and style sheets are removed. Press “Back to design” to see the result." })), code];
}

function drawCompose() {
  const draft = S.draft;
  const bind = (node, name) => {
    node.value = draft[name];
    node.oninput = () => { draft[name] = node.value; changed(); };
    return node;
  };
  const field = (label, node) => el("div", { className: "field" }, el("label", { textContent: label }), node);
  const address = (id) => {
    const node = bind(input({ id }), id);
    suggest(node);
    return node;
  };
  for (const id of ["to", "cc", "bcc"]) draft[id] ??= "";
  const from = el("select", {}, ...S.accounts.map((a) => el("option", { value: a.address, textContent: `${a.name} <${a.address}>` })));
  const language = () => accountOf(draft.account)?.lang || S.settings.lang;
  const editor = el("div", { className: "editor", id: "body", contentEditable: "true", spellcheck: true, lang: language() });
  editor.innerHTML = draft.html;             // cleaned by the engine; the page's policy blocks any script
  const typed = () => { draft.html = editor.innerHTML; changed(); };
  editor.oninput = typed;
  const chips = el("div", { className: "chips" }, ...draft.files.map((file, i) => btn(`${file.name}  ✕`,
    () => { draft.files.splice(i, 1); changed(); drawCompose(); }, { name: "clip", className: "ghost", title: "Remove attachment" })));
  from.addEventListener("change", () => { editor.lang = language(); drawCompose(); });
  const sendButton = btn("Send", () => send(sendButton), { name: "send", className: "primary", title: "Send (Ctrl+Enter)" });
  const to = address("to");
  const important = btn("Important", () => { draft.importance = !draft.importance; important.classList.toggle("danger", draft.importance); changed(); }, { name: "flag", className: draft.importance ? "danger" : "" });
  const notice = draft.notice ? btn("Warning", () => {
    const found = editor.querySelector("#dona-notice");
    if (found) found.remove();
    else editor.insertAdjacentHTML("beforeend", draft.notice);      // made by the engine from your text
    notice.classList.toggle("on", !found);
    typed();
  }, { className: editor.querySelector("#dona-notice") ? "toggle on" : "toggle", title: "Add or remove the notice under your signature" }) : null;
  const mode = btn(draft.code ? "Back to design" : "HTML code", async () => {
    try {
      // what was pasted is cleaned before it is ever drawn as part of the app
      if (draft.code) draft.html = await api("clean_html", draft.html);
      draft.code = !draft.code;
      changed();
      if (S.draft === draft) drawCompose();
    } catch (error) { fail(error); }
  }, { className: "ghost codeMode", title: "Write or paste the message as HTML" });
  const writing = draft.code ? codeEditor(draft) : [writingBar(editor, typed), editorTools(editor, typed), editor];
  $("reader").replaceChildren(el("div", { className: "compose" },
    el("div", { className: "bar" }, sendButton,
      btn("Attach", async () => {
        try {
          const files = await api("attach", draft.id);
          if (!files.length) return;
          draft.files.push(...files);
          changed();
          if (S.draft === draft) drawCompose();
        } catch (error) { fail(error); }
      }, { name: "clip" }), important, draft.code ? null : notice, mode,
      el("span", { className: "grow" }), el("span", { className: "saved" }), btn("Discard", discard, { name: "trash" })),
    field("From", bind(from, "account")), field("To", to), field("Cc", address("cc")), field("Bcc", address("bcc")),
    field("Subject", bind(input({ id: "subject" }), "subject")),
    chips, ...writing));
  if (draft.to) editor.focus(); else to.focus();
}

// ---------- commands ----------

function showView(name) {
  S.view = name;
  for (const view of ["mail", "calendar", "people"]) $(`${view}View`).hidden = view !== name;
  for (const b of document.querySelectorAll("#rail [data-view]")) b.classList.toggle("on", b.dataset.view === name);
  $("searchForm").style.visibility = name === "mail" ? "" : "hidden";
}

const COMMANDS = {
  mail: () => (S.view === "mail" ? choose(ALL, "Inbox") : showView("mail")),
  calendar: () => { showView("calendar"); drawCalendar(); },
  people: () => { showView("people"); drawPeople(); },
  toggleTree: () => (S.view === "mail" ? setting({ treeCollapsed: !S.settings.treeCollapsed }) : document.querySelector(`#${S.view}View .side`)?.toggleAttribute("hidden")),
  new: () => compose("new"),
  reply: () => compose("reply"),
  replyall: () => compose("replyall"),
  forward: () => compose("forward"),
  delete: () => act("delete"),
  archive: () => act("archive"),
  junk: () => act("junk"),
  move: (button) => {
    const rows = S.selected.size ? selection() : S.current && !S.current.draftId ? [S.current] : [];
    if (!rows.length) return toast("Select a message first.");
    if (rows.some((r) => r.account !== rows[0].account)) return toast("Select messages from one account to move them together.");
    const folders = [...["Inbox", "Archive", "Junk", "Trash"].map((k) => ({ key: k, name: NAMES[k] })), ...(S.folders[rows[0].account] || [])];
    menu(button, folders.filter((f) => f.key !== rows[0].folder).map((f) => [f.name, () => act("move", f.key, rows), FOLDER_ICONS[f.key] || "folder"]));
  },
  toggleRead: () => act((S.selected.size ? selection()[0] : S.current)?.seen ? "unread" : "read"),
  toggleFlag: () => act((S.selected.size ? selection()[0] : S.current)?.flagged ? "unflag" : "flag"),
  sync: refresh,
  settings: () => openSettings(),
  addAccount,
  signatures: () => openSettings("Signatures"),
  notifications: () => openSettings("Notifications"),
  phoneSync: () => openSettings("Phone sync"),
  privacy: () => openSettings("Privacy"),
  security: () => openSettings("Security"),
  about: () => about(),
  block: () => blockSender(S.current && !S.current.draftId ? person(S.current.sender).address.toLowerCase() : ""),
  newEvent: () => { showView("calendar"); drawCalendar(); newEvent(); },
  newContact: async () => { showView("people"); await drawPeople(); editContact(); },
  favourite: () => toggleFavourite(S.account, S.folder),
  paneRight: () => setting({ pane: "right" }),
  paneBottom: () => setting({ pane: "bottom" }),
  paneOff: () => setting({ pane: "off" }),
  togglePreview: () => setting({ preview: !S.settings.preview }),
  toggleCompact: () => setting({ density: S.settings.density === "compact" ? "comfortable" : "compact" }),
  toggleFavourites: () => setting({ showFavourites: !S.settings.showFavourites }),
  toggleDark: () => setting({ theme: S.settings.theme === "dark" ? "light" : "dark" }),
  ribbonSize: () => setting({ ribbonCompact: !S.settings.ribbonCompact }),
  newFolder: async () => {
    if (S.account === ALL) return toast("First click a folder of the account that should get the new folder.");
    const name = input({ required: true });
    if (!(await modal("New folder", [el("div", { className: "form" }, ...formRow("Folder name", name))]))) return;
    try {
      await api("create_folder", S.account, name.value);
      S.folders = await api("folders");
      drawTree();
    } catch (error) { fail(error); }
  },
  signout: async () => {
    if (!confirm("Sign out? The saved passwords and the mail cached on this PC are removed. Drafts are kept.")) return;
    try { await api("forget"); await loadState(); } catch (error) { return fail(error); }
    Object.assign(S, { rows: [], total: 0, current: null, draft: null, unread: {} });
    drawTree(); drawList(); drawReader();
  },
};

document.addEventListener("click", (event) => {
  if (!event.target.closest("#menu")) $("menu").hidden = true;
  const button = event.target.closest("[data-do]");
  if (button) COMMANDS[button.dataset.do](button);
}, true);

// the window buttons in the blue bar, in place of the Windows title bar
async function windowButton(name) {
  const maximised = await api("window", name);
  const button = $("maximise");
  if (button.dataset.maximised === String(maximised)) return;
  button.dataset.maximised = maximised;
  button.dataset.window = maximised ? "restore" : "maximise";
  button.title = maximised ? "Restore" : "Maximise";
  button.replaceChildren(icon(maximised ? "winRestore" : "winMax"));
}
for (const button of document.querySelectorAll("[data-window]")) button.onclick = () => windowButton(button.dataset.window).catch(fail);
let resizeTimer;
addEventListener("resize", () => {
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(() => windowButton("state").catch(() => {}), 150);
});

for (const tab of document.querySelectorAll("[data-tab]")) {
  tab.onclick = () => {
    for (const other of document.querySelectorAll("[data-tab]")) other.classList.toggle("on", other === tab);
    for (const panel of document.querySelectorAll("[data-panel]")) panel.hidden = panel.dataset.panel !== tab.dataset.tab;
  };
}

$("filter").onchange = (event) => { S.filter = event.target.value; drawList(); };
$("searchForm").onsubmit = (event) => {
  event.preventDefault();
  Object.assign(S, { query: $("search").value.trim(), current: null, draft: null, rows: [] });
  drawReader();
  load();
};
$("search").addEventListener("search", () => { if (!$("search").value && S.query) $("searchForm").requestSubmit(); });

// drag the gaps to resize the folder and list columns
for (const split of document.querySelectorAll(".split")) {
  split.onpointerdown = (event) => {
    if (split.dataset.split === "listWidth" && S.settings.pane !== "right") return;
    event.preventDefault();
    const name = split.dataset.split, start = event.clientX, width = S.settings[name];
    let now = width;
    split.setPointerCapture(event.pointerId);
    split.onpointermove = (move) => {
      now = Math.round(Math.min(Math.max(width + move.clientX - start, name === "folderWidth" ? 170 : 260), name === "folderWidth" ? 420 : 640));
      S.settings[name] = now;
      applySettings();
    };
    split.onpointerup = () => { split.onpointermove = split.onpointerup = null; setting({ [name]: now }); };
  };
}

document.addEventListener("keydown", (event) => {
  if ($("dialog").open || !S.accounts.length) return;
  if (event.key === "Escape") { $("menu").hidden = true; $("viewer").hidden = true; $("viewer").replaceChildren(); return; }
  if (S.view !== "mail") return;
  const active = document.activeElement;
  const typing = /INPUT|TEXTAREA|SELECT/.test(active.tagName) || active.isContentEditable;
  const k = event.key.toLowerCase();
  const run = (name) => { event.preventDefault(); COMMANDS[name](); };
  if (k === "f5") return run("sync");
  if (event.ctrlKey && k === "n") return run("new");
  if (event.ctrlKey && k === "enter" && S.draft) return document.querySelector(".compose .primary").click();
  if (typing) return;
  if (event.ctrlKey && k === "r") return run(event.shiftKey ? "replyall" : "reply");
  if (event.ctrlKey && k === "f") return run("forward");
  if (event.ctrlKey && k === "a") { event.preventDefault(); visibleRows().forEach((r) => S.selected.add(key(r))); return drawList(); }
  if (event.ctrlKey || event.altKey) return;
  if (k === "delete") return run("delete");
  if (k === "insert") return run("toggleFlag");
  if (k === "e") return run("archive");
  if (k === "u") return run("toggleRead");
  if (k === "arrowdown" || k === "arrowup") {
    event.preventDefault();
    const rows = visibleRows(), at = rows.findIndex((r) => key(r) === key(S.current));
    const next = rows[Math.min(Math.max(at + (k === "arrowdown" ? 1 : -1), 0), rows.length - 1)];
    if (next && key(next) !== key(S.current)) {
      openRow(next);
      document.querySelector(".row.on")?.scrollIntoView({ block: "nearest" });
    }
  }
});

async function loadState() {
  const state = await api("state");
  Object.assign(S, { version: state.version, accounts: state.accounts, providers: state.providers, domains: state.domains, settings: state.settings, signedIn: state.signedIn });
  applySettings();
  drawTree();
  welcome();
}

// Nothing behind the welcome screen can be used until there is an account.
function welcome() {
  const none = !S.accounts.length;
  $("welcome").hidden = !none;
  $("shell").inert = none;
  document.body.classList.toggle("noAccount", none);
}

// The engine reports new mail and reminders as they happen.
async function listen() {
  for (;;) {
    try {
      const events = await api("events");
      let reload = false;
      for (const event of events) {
        if (event.type === "stop") return;
        if (event.type === "sync") { loadContacts(); drawCalendar(); if (!$("dialog").open) drawPeople(); continue; }
        if (event.type === "reminder") { toast(`Reminder: ${event.title} (${event.when})`); continue; }
        if (event.new) toast(`${event.new} new message(s) for ${accountOf(event.account)?.name || event.account}`);
        if (S.folder === "Inbox" && !S.query && (S.account === ALL || S.account === event.account)) reload = true;
      }
      if (events.some((e) => e.type === "mail")) countUnread();
      if (reload) load(true);
    } catch {
      await new Promise((done) => setTimeout(done, 5000));
    }
  }
}

async function start() {
  for (const node of document.querySelectorAll("[data-icon]")) node.prepend(icon(node.dataset.icon));
  await loadState();
  S.folders = await api("folders");
  drawTree();
  drawList();
  drawReader();
  if (S.signedIn) refresh();
  else if (S.accounts.length) askPassword();
  api("watch").catch(fail);
  listen();
  checkUpdates();
  setInterval(checkUpdates, 6 * 60 * 60 * 1000);
  loadContacts();
  // a safety net behind the live connection, for folders other than the inbox
  setInterval(() => { if (S.signedIn && !S.query && !S.selected.size) { load(true); countUnread(); } }, 3 * 60 * 1000);
}

// Right-click gives spelling suggestions and copy/paste; elsewhere the browser's page menu is not useful.
document.addEventListener("contextmenu", (event) => {
  if (!event.target.closest("input, textarea, [contenteditable=true]") && !getSelection().toString()) event.preventDefault();
});

// The window can announce that it is ready more than once. Starting twice doubled every icon and button.
let started = false;
window.addEventListener("pywebviewready", () => {
  if (started) return;
  started = true;
  start().catch(fail);
});
