// Attachment viewer, AI help, spelling and grammar. Loaded after app.js and uses its helpers.
// Everything from emails or AI services is put on screen with textContent only.

const LANGUAGES = [["en-GB", "English (British)"], ["en-US", "English (American)"], ["fr", "French"], ["de-DE", "German"],
  ["es", "Spanish"], ["it", "Italian"], ["nl", "Dutch"], ["pt-PT", "Portuguese"]];
const TRANSLATE = ["English", "French", "Albanian", "Bengali", "Arabic", "German", "Italian", "Spanish", "Turkish", "Hindi", "Urdu", "Chinese"];

// ---------- attachments ----------

const fileSize = (bytes) => bytes > 1048576 ? `${(bytes / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;

function attachmentChips(row, files) {
  const where = [row.account, row.folder, row.uid];
  const save = async (file) => {
    if (/\.(exe|scr|com|pif|bat|cmd|ps1|vbs|vbe|js|jse|wsf|hta|msi|msix|jar|lnk|reg|iso|img|vhd|cpl|dll|apk|html?|docm|xlsm|pptm)$/i.test(file.name)
      && !confirm(`${file.name} can harm this PC or steal a password.\n\nSave it only if you expected it from this person. Save anyway?`)) return;
    try {
      const path = await api("save_attachment", ...where, file.index);
      if (path) toast(`Saved ${path}`);
    } catch (error) { fail(error); }
  };
  return el("div", { className: "chips" }, ...files.map((file) => el("span", { className: "bar" },
    btn(`${file.name}  (${fileSize(file.size)})`, () => viewFile(where, file, files, save), { name: "clip", className: "ghost", title: "View" }),
    btn("Save", () => save(file), { title: `Save ${file.name}` }),
    /\.ics$/i.test(file.name) ? btn("Add to calendar", () => addInvitation(where, file), { name: "calendar", className: "ghost" }) : null)));
}

async function addInvitation(where, file) {
  try {
    const events = await api("invitation", ...where, file.index);
    if (!events.length) return toast("There is no event in this file.");
    const lines = events.slice(0, 10).map((e) => el("p", { textContent:
      `${e.cancelled ? "CANCELLED: " : ""}${e.title} — ${e.start.replace("T", e.allDay ? " (all day) " : " at ").slice(0, e.allDay ? 20 : 30)}${e.location ? ` — ${e.location}` : ""}` }));
    if (!(await modal("Add to calendar", lines, { ok: "Add" }))) return;
    const result = await api("add_invitation", ...where, file.index);
    toast(`Calendar: ${result.added} added, ${result.updated} updated, ${result.removed} removed.`);
  } catch (error) { fail(error); }
}

async function viewFile(where, file, files, save) {
  let shown;
  try { shown = await api("view_attachment", ...where, file.index); } catch (error) { return fail(error); }
  if (shown.kind === "window") return;           // PDF, in its own window
  if (shown.kind === "open" || shown.kind === "none") {
    const can = shown.kind === "open";
    const text = can ? "Open a copy in the program Windows uses for this file, or keep it with Save."
      : "For your safety this kind of file is not opened from an email. Save it only if you trust the sender.";
    if (!(await modal(file.name, [el("p", { textContent: text })], { ok: can ? "Open" : "Save" }))) return;
    if (!can) return save(file);
    try { await api("open_outside", ...where, file.index); } catch (error) { fail(error); }
    return;
  }
  const box = $("viewer");
  const close = () => { box.hidden = true; box.replaceChildren(); };
  let scale = 0, turn = 0, node;
  const tools = [];
  if (shown.kind === "image") {
    node = el("img", { src: shown.url, alt: shown.name });
    const apply = () => {
      node.style.maxWidth = scale ? "none" : "96%";
      node.style.maxHeight = scale ? "none" : "96%";
      node.style.width = scale ? `${node.naturalWidth * scale}px` : "";
      node.style.transform = `rotate(${turn}deg)`;
    };
    const zoom = (by) => { scale = Math.min(8, Math.max(0.1, (scale || node.clientWidth / node.naturalWidth) * by)); apply(); };
    apply();
    node.onwheel = (event) => { if (event.ctrlKey) { event.preventDefault(); zoom(event.deltaY < 0 ? 1.15 : 0.87); } };
    tools.push(btn("−", () => zoom(0.8), { title: "Smaller" }), btn("+", () => zoom(1.25), { title: "Larger" }),
      btn("Fit", () => { scale = 0; apply(); }), btn("Rotate", () => { turn = (turn + 90) % 360; apply(); }));
    const pictures = files.filter((f) => /\.(png|jpe?g|gif|webp|bmp)$/i.test(f.name));
    const at = pictures.findIndex((f) => f.index === file.index);
    const go = (n) => viewFile(where, pictures[(at + n + pictures.length) % pictures.length], files, save);
    if (pictures.length > 1) tools.push(btn("‹ Previous", () => go(-1)), btn("Next ›", () => go(1)));
  } else if (shown.kind === "text") {
    node = el("pre", { textContent: shown.text });
  } else {
    node = el(shown.kind === "video" ? "video" : "audio", { src: shown.url, controls: true, autoplay: true });
    if (shown.kind === "video") node.style.cssText = "max-width:96%;max-height:96%";
  }
  box.replaceChildren(el("div", { className: "bar" }, el("strong", { textContent: shown.name }), el("span", { className: "grow" }),
    ...tools, btn("Save", () => save(file)), btn("Close (Esc)", close)), el("div", { className: "body" }, node));
  box.hidden = false;
}

// ---------- AI ----------

const HOSTS = { claude: "https://console.anthropic.com", openai: "https://platform.openai.com/api-keys", gemini: "https://aistudio.google.com/apikey",
  deepseek: "https://platform.deepseek.com/api_keys", moonshot: "https://platform.moonshot.ai", openrouter: "https://openrouter.ai/keys", ollama: "https://ollama.com" };
let AI = null;

function aiSettings(redraw) {
  const box = el("div", {}, el("p", { textContent: "Loading…" }));
  (async () => {
    try { AI = await api("ai_state"); } catch (error) { return fail(error); }
    let chosen = AI.provider || "claude";
    const draw = () => {
      const provider = AI.providers.find((p) => p.key === chosen);
      const pick = select(AI.providers.map((p) => [p.key, `${p.label}${p.saved ? "  ✓ key saved" : ""}`]), chosen, (e) => { chosen = e.target.value; draw(); });
      const key = input({ type: "password", id: "aiKey", autocomplete: "off", placeholder: provider.saved ? "Saved and hidden. Type a new one to replace it." : "Paste the API key" });
      const url = input({ value: AI.customUrl, placeholder: "https://server.example/v1" });
      const names = el("datalist", { id: "aiModels" });
      const model = input({ value: AI.models[chosen] || "", id: "aiModel", placeholder: "Press “List models”, then choose" });
      model.setAttribute("list", "aiModels");
      const status = el("p", { className: "small" });
      const store = async (withModel) => {
        AI = await api("ai_configure", chosen, withModel ? model.value : "", key.value, chosen === "custom" ? url.value : null);
        key.value = "";
      };
      const list = btn("List models", async () => {
        status.textContent = "Asking the service…";
        try {
          await store(false);
          const models = await api("ai_models", chosen);
          names.replaceChildren(...models.map((value) => el("option", { value })));
          model.value = "";
          status.textContent = models.length ? `${models.length} models. Click the Model box to choose.` : "The service listed no models.";
          model.focus();
        } catch (error) { status.textContent = error.message; }
      }, { className: "ghost" });
      const saveButton = btn("Save and use", async () => {
        try {
          await store(true);
          draw();
          toast(model.value ? `AI help now uses ${provider.label}.` : "Saved. Choose a model as well.");
        } catch (error) { status.textContent = error.message; }
      }, { className: "primary" });
      box.replaceChildren(
        el("p", { textContent: "Summaries, translations and reply suggestions use the service you choose here, with your own API key. The service may charge for use." }),
        el("div", { className: "form" }, ...formRow("Service", pick),
          ...(chosen === "custom" ? formRow("Server address", url) : []),
          ...(chosen === "ollama" ? [] : formRow("API key", key)),
          ...formRow("Model", el("div", { className: "bar" }, model, list, names))),
        status,
        el("div", { className: "bar" }, saveButton,
          HOSTS[chosen] ? btn(chosen === "ollama" ? "Get Ollama" : "Get a key", () => api("open_link", HOSTS[chosen]).catch(fail), { className: "ghost" }) : null,
          provider.saved ? btn("Delete key", async () => {
            try { AI = await api("ai_remove_key", chosen); draw(); } catch (error) { fail(error); }
          }, { className: "ghost danger" }) : null),
        el("p", { className: "small", textContent: "Keys are encrypted for your Windows account and are never shown again. Ollama keeps everything on this PC." }));
    };
    draw();
  })();
  return [box];
}

// Returns true when a service is set up and the person agreed to send it text.
async function aiReady() {
  try {
    AI = await api("ai_state");
    const provider = AI.providers.find((p) => p.key === AI.provider);
    if (!provider || !provider.ready || !AI.models[AI.provider]) {
      toast("Set up an AI service first: choose it, add the key, pick a model, then Save and use.");
      openSettings("AI");
      return false;
    }
    if (provider.key !== "ollama" && !AI.consent.includes(provider.key)) {
      if (!(await modal("Send text to an AI service?", [el("p", { textContent: `The text of the message is sent to ${provider.label} (${provider.host}) each time you use AI help. Do not use it for passport copies or other sensitive data you may not share.` })], { ok: "Allow" }))) return false;
      await api("ai_allow", provider.key);
    }
    return true;
  } catch (error) { fail(error); return false; }
}

function answerBox(holder, title) {
  holder.querySelector(".answer")?.remove();
  const text = el("div", { className: "text", textContent: "Thinking…" });
  const actions = el("div", { className: "bar" });
  const box = el("div", { className: "answer" }, el("div", { className: "bar" }, el("strong", { textContent: title }), el("span", { className: "grow" }),
    btn("✕", () => box.remove(), { title: "Close" })), text, actions);
  return { box, text, actions };
}

// Puts AI text at the top of a new reply, for the person to check and send.
async function useAsReply(answer) {
  await compose("reply");
  if (!S.draft) return;
  const safe = el("div", { textContent: answer }).innerHTML.replace(/\n/g, "<br>");
  S.draft.html = `<div>${safe}</div>${S.draft.html}`;
  dirty = true;
  drawCompose();
  saveDraft();
}

async function askAi(row, task, option, title) {
  if (!(await aiReady())) return;
  const bar = document.querySelector(".aiBar");
  if (!bar || key(S.current) !== key(row)) return;
  const view = answerBox(bar.parentNode, title);
  bar.after(view.box);
  try {
    const answer = await api("ai_on_message", task, row.account, row.folder, row.uid, option);
    view.text.textContent = answer;
    view.actions.replaceChildren(btn("Copy", () => navigator.clipboard.writeText(answer).then(() => toast("Copied.")), { className: "ghost" }),
      task === "reply" ? btn("Use as reply", () => useAsReply(answer), { className: "primary" }) : null);
  } catch (error) { view.text.textContent = error.message; }
}

function aiBar(row, from) {
  const choose = (button, entries) => menu(button, entries);
  const translate = btn("Translate ▾", (e) => { e.stopPropagation(); choose(translate, TRANSLATE.map((language) =>
    [language, () => { setting({ translateTo: language }); askAi(row, "translate", language, `Translation (${language})`); }])); }, { className: "ghost" });
  const reply = btn("Suggest reply ▾", (e) => { e.stopPropagation(); choose(reply, [["Polite and concise", "Polite and concise"], ["Say yes, accept", "Accept politely"],
    ["Say no, decline", "Decline politely"], ["Ask for more details", "Ask politely for the missing details"], ["Formal, in French", "Formal, written in French"]]
    .map(([label, tone]) => [label, () => askAi(row, "reply", tone, "Suggested reply")])); }, { className: "ghost" });
  return el("div", { className: "aiBar" },
    btn("Summarise", () => askAi(row, "summarize", "English", "Summary"), { name: "spark", className: "ghost" }), translate, reply,
    btn("Add sender to contacts", () => { showView("people"); drawPeople(); editContact({ name: from.name, emails: [from.address] }); }, { name: "userPlus", className: "ghost" }));
}

// ---------- spelling and grammar ----------

// The words the person typed, without the quoted message below the line, with their places in the page.
function typedText(editor) {
  let text = "";
  const parts = [];
  const stop = editor.querySelector("hr");
  const walk = (node) => {
    if (node === stop) return false;
    if (node.id === "dona-signature" || node.id === "dona-notice") return true;
    if (node.nodeType === 3) {
      parts.push({ node, at: text.length });
      text += node.data.replace(/\u00a0/g, " ");
      return true;
    }
    for (const child of node.childNodes) if (!walk(child)) return false;
    if (/^(DIV|P|BR|LI|TR|H\d|BLOCKQUOTE)$/.test(node.nodeName) && node !== editor) text += "\n";
    return true;
  };
  walk(editor);
  return { text, parts };
}

function replaceAt(editor, offset, length, value) {
  const { parts } = typedText(editor);
  const find = (position, end) => {
    const part = [...parts].reverse().find((p) => (end ? p.at < position : p.at <= position));
    return part && position - part.at <= part.node.data.length ? [part.node, position - part.at] : null;
  };
  const from = find(offset, false), to = find(offset + length, true);
  if (!from || !to) return false;
  const range = document.createRange();
  range.setStart(...from);
  range.setEnd(...to);
  range.deleteContents();
  range.insertNode(document.createTextNode(value));
  return true;
}

async function checkGrammar(editor, typed) {
  try {
    AI = await api("ai_state");
    if (!AI.grammarOk) {
      if (!(await modal("Check grammar online?", [el("p", { textContent: "The words you typed are sent to the free LanguageTool service (api.languagetool.org) each time you press Check grammar. The quoted message below your text is not sent." })], { ok: "Allow" }))) return;
      await api("ai_allow", "grammar");
    }
  } catch (error) { return fail(error); }
  const view = answerBox(editor.parentNode, "Grammar and spelling");
  editor.before(view.box);
  let issues;
  try { issues = await api("grammar", typedText(editor).text, editor.lang); }
  catch (error) { view.text.textContent = error.message; return; }
  const draw = () => {
    const { text } = typedText(editor);
    view.text.textContent = issues.length ? `${issues.length} suggestion(s)` : "No problems found.";
    view.actions.replaceChildren();
    view.box.querySelectorAll(".issue").forEach((n) => n.remove());
    for (const issue of issues) {
      const word = text.slice(issue.offset, issue.offset + issue.length);
      const drop = () => { issues = issues.filter((i) => i !== issue); draw(); };
      view.box.append(el("div", { className: "issue" }, el("mark", { textContent: word }), el("span", { textContent: issue.message }),
        ...issue.choices.map((choice) => btn(choice || "(remove)", () => {
          if (typedText(editor).text.slice(issue.offset, issue.offset + issue.length) !== word || !replaceAt(editor, issue.offset, issue.length, choice)) {
            toast("The text changed. Check again.");
            return view.box.remove();
          }
          typed();
          for (const other of issues) if (other.offset > issue.offset) other.offset += choice.length - issue.length;
          drop();
        }, { className: "ghost" })), btn("Ignore", drop)));
    }
  };
  draw();
  sentenceCheck(editor, typed, view.box);
}

// Whole sentences that read badly, rewritten. LanguageTool finds mistakes; rebuilding a sentence needs the AI service.
async function sentenceCheck(editor, typed, box) {
  const section = el("div", { className: "sentences" });
  box.append(section);
  const title = el("strong", { textContent: "Sentence structure" });
  const note = el("div", { className: "small" });
  const run = async () => {
    if (!(await aiReady())) return;
    section.replaceChildren(title, note);
    note.textContent = "Reading your sentences…";
    try {
      const found = await api("ai_sentences", typedText(editor).text.trim(), editor.lang);
      note.textContent = found.length ? `${found.length} sentence(s) could be better.` : "Your sentences read well.";
      for (const item of found) {
        const row = el("div", { className: "issue sentence" });
        row.append(el("div", {}, el("s", { textContent: item.original }), el("div", { textContent: item.better }),
          el("div", { className: "small", textContent: item.why })),
        btn("Use this", () => {
          const at = typedText(editor).text.indexOf(item.original);
          if (at < 0 || !replaceAt(editor, at, item.original.length, item.better)) return toast("The text changed. Check again.");
          typed();
          row.remove();
        }, { className: "ghost" }), btn("Ignore", () => row.remove()));
        section.append(row);
      }
    } catch (error) { note.textContent = error.message; }
  };
  let ready = false;
  try {
    AI = await api("ai_state");
    const provider = AI.providers.find((p) => p.key === AI.provider);
    ready = Boolean(provider?.ready && AI.models[AI.provider] && (provider.key === "ollama" || AI.consent.includes(provider.key)));
  } catch { /* the button below still explains what is needed */ }
  if (ready) return run();
  note.textContent = "Rewriting sentences needs an AI service: your own API key, or Ollama, which is free and runs on this PC.";
  section.replaceChildren(title, note, btn("Check my sentences", run, { name: "spark", className: "ghost" }));
}

async function polish(editor, typed) {
  const mine = typedText(editor).text.trim();
  if (!mine) return toast("Write something first.");
  if (!(await aiReady())) return;
  const view = answerBox(editor.parentNode, "Improved by AI");
  editor.before(view.box);
  try {
    const language = LANGUAGES.find((l) => l[0] === editor.lang)?.[1];
    const answer = await api("ai_task", "polish", mine, language);
    view.text.textContent = answer;
    view.actions.replaceChildren(btn("Copy", () => navigator.clipboard.writeText(answer).then(() => toast("Copied.")), { className: "ghost" }),
      btn("Replace my text", () => {
        // the quoted message stays; only what was typed above it is replaced
        const stop = editor.querySelector("hr");
        const range = document.createRange();
        range.selectNodeContents(editor);
        if (stop) { let top = stop; while (top.parentNode !== editor) top = top.parentNode; range.setEndBefore(top); }
        range.deleteContents();
        const block = el("div", { textContent: answer });
        block.innerHTML = block.innerHTML.replace(/\n/g, "<br>");
        editor.prepend(block);
        typed();
        view.box.remove();
      }, { className: "primary" }));
  } catch (error) { view.text.textContent = error.message; }
}

function writingBar(editor, typed) {
  const language = select(LANGUAGES, editor.lang, (e) => {
    // an account with its own language keeps it; the choice then counts for this message only
    if (!accountOf(S.draft?.account)?.lang) setting({ lang: e.target.value });
    editor.lang = e.target.value;
    editor.blur();                  // makes the spelling underlines redraw in the new language
    editor.focus();
  });
  language.title = "Writing language";
  return el("div", { className: "bar" }, language,
    btn("Check grammar", () => checkGrammar(editor, typed), { className: "ghost" }),
    btn("Improve with AI", () => polish(editor, typed), { name: "spark", className: "ghost" }));
}

// ---------- settings pages ----------

function notificationSettings() {
  return [el("div", { className: "form" }, ...formRow("Windows notifications", input({ type: "checkbox", checked: S.settings.notify, onchange: (e) => setting({ notify: e.target.checked }) }))),
    el("p", { className: "small", textContent: "New mail in any inbox is announced while Dona Mail is open or minimised. Each account can differ: Account settings, Preferences. Calendar reminders are announced too, even with this off. If nothing appears, check Windows Settings, System, Notifications, and Do not disturb." }),
    btn("Send a test notification", () => api("test_notification").catch(fail), { className: "ghost" })];
}

function syncSettings() {
  const box = el("div", {}, el("p", { textContent: "Loading…" }));
  const show = (state) => {
    const ticks = new Map(), urls = new Map();
    const read = () => [[...ticks].filter(([, t]) => t.checked).map(([a]) => a), primary.value,
      Object.fromEntries([...urls].map(([a, u]) => [a, u.value]))];
    const work = async (label, run) => {
      note.textContent = label;
      try { show(await run()); } catch (error) { note.textContent = error.message; }
    };
    const apply = (andSync) => work(andSync ? "Syncing…" : "Saving…", async () => {
      const saved = await api("sync_configure", ...read());
      return andSync ? api("sync_now") : saved;
    });
    const rows = state.accounts.map((a) => {
      const tick = input({ type: "checkbox", checked: a.on, disabled: Boolean(a.why) });
      ticks.set(a.address, tick);
      const url = input({ type: "url", value: a.url, placeholder: a.server || "https://server address" });
      urls.set(a.address, url);
      url.onchange = () => apply(false);
      tick.onchange = () => apply(false);
      const s = a.status;
      const said = a.why || (!a.on ? "" : !s ? "Not synced yet." : s.error ||
        `Synced at ${new Date(s.at * 1000).toLocaleTimeString("en-GB", { hour: "2-digit", minute: "2-digit" })}: ${s.up} sent, ${s.down} received.`);
      return el("div", { className: "syncRow" },
        el("label", { className: "bar" }, tick, el("strong", { textContent: a.name }), el("span", { className: "small", textContent: a.address })),
        said ? el("div", { className: "small", textContent: said }) : null,
        s?.paused && a.on ? btn("Delete them", () => work("Syncing…", () => api("sync_now", true)), { className: "ghost danger" }) : null,
        a.why || a.url ? el("div", { className: "bar" }, el("span", { className: "small", textContent: "Server" }), url) : null);
    });
    const on = state.accounts.filter((a) => a.on);
    const primary = select([["", "No account (stay on this PC)"], ...on.map((a) => [a.address, `${a.name} <${a.address}>`])], state.primary);
    primary.onchange = () => apply(false);
    const note = el("div", { className: "small" });
    const server = on.find((a) => a.address === state.primary) || on[0];
    const where = server ? server.server.replace(/^https?:\/\//, "").replace(/\/$/, "") : "your mail provider's server";
    box.replaceChildren(
      el("p", { textContent: "Tick the accounts whose calendar your phone should show. Dona Mail then keeps both the same." }),
      ...rows,
      el("div", { className: "form" }, ...formRow("Contacts and “This PC” events go to", primary)),
      el("p", { className: "small", textContent: "Anyone who can sign in to that mailbox can see them, so pick your own account, not a student's." }),
      el("div", { className: "bar" }, btn("Sync now", () => apply(true), { className: "primary" })), note,
      el("h3", { textContent: "On your phone" }),
      el("p", { className: "small", textContent: `iPhone: Settings, Apps, Calendar, Calendar Accounts, Add Account, Other. Choose “Add CalDAV Account”, then again “Add CardDAV Account” for contacts. Server: ${where}. User name: the full email address. Password: the mailbox password (an app password if two-step sign-in is on).` }),
      el("p", { className: "small", textContent: `Android: install DAVx⁵, choose “Login with URL and user name”, enter https://${where}, the email address and the password, then tick the calendar and contacts.` }));
  };
  api("sync_state").then(show).catch((error) => { box.textContent = error.message; });
  return [box];
}

function writingSettings() {
  return [el("div", { className: "form" }, ...formRow("Writing language", select(LANGUAGES, S.settings.lang, (e) => setting({ lang: e.target.value })))),
    el("p", { className: "small", textContent: "Red underlines come from the Windows spelling checker: right-click a word for suggestions. A language needs to be installed in Windows Settings, Time and language, to be checked. “Check grammar” also checks grammar, using LanguageTool." })];
}

// ---------- protection ----------

const RISK = { danger: "Dangerous", caution: "Suspicious", spam: "Spam" };

// A short label in the message list.
function riskTag(row) {
  const kind = row.level === "danger" ? "danger" : row.spam ? "spam" : row.level;
  return kind ? el("span", { className: `risk ${kind}`, textContent: RISK[kind] }) : null;
}

async function listSender(which, entry, on = true) {
  try {
    await api("sender_list", which, entry, on);
    await loadState();
    return true;
  } catch (error) { fail(error); return false; }
}

async function blockSender(address) {
  if (!address) return toast("Select a message first.");
  const ok = await modal("Block sender", [el("p", { textContent: `Mail from ${address} will go to Junk Email, now and from now on. You can undo this under Settings, Security.` })], { ok: "Block" });
  if (!ok || !(await listSender("blocked", address))) return;
  toast(`${address} is blocked.`);
  if (S.current && S.folder === "Inbox") await act("junk", null, [S.current]);
  load(true);
}

// What the app noticed about the open message, and what can be done about it.
function securityBar(row, found) {
  if (!found) return null;
  const junk = row.folder === "Junk";
  const level = found.level || (found.spam || junk ? "spam" : "");
  if (!level) {
    return found.verified ? el("div", { className: "verified", title: "The sender's domain confirmed it sent this message (DMARC)." }, icon("shield"),
      el("span", { textContent: "Sender verified" })) : null;
  }
  const title = { danger: "Be careful: this looks like a scam or a forged message", caution: "Check this message before you trust it", spam: "This is marked as spam" }[level];
  const trust = async () => {
    if (!(await modal("Trust this sender?", [el("p", { textContent: `Warnings about names and links are no longer shown for ${found.address}. A forged sender or a program attached is still reported.` })], { ok: "Trust" }))) return;
    if (await listSender("safe", found.address)) { load(true); openRow(row); }
  };
  return el("div", { className: `guard ${level}`, role: "alert" }, icon("shield"),
    el("div", {}, el("strong", { textContent: title }),
      found.reasons.length ? el("ul", {}, ...found.reasons.map((why) => el("li", { textContent: why }))) : null,
      el("div", { className: "bar" },
        junk ? null : btn("Move to Junk", () => act("junk", null, [row]), { className: "ghost", name: "junk" }),
        found.address ? btn("Block sender", () => blockSender(found.address), { className: "ghost" }) : null,
        found.address && !found.trusted ? btn("I trust this sender", trust, { className: "ghost" }) : null,
        btn("Delete", () => act("delete", null, [row]), { className: "ghost", name: "trash" }))));
}

function securitySettings(redraw) {
  const check = (label, key, note) => [toggle(label, S.settings[key], (on) => setting({ [key]: on })), el("p", { className: "small", textContent: note })];
  const senders = (which, title, note) => {
    const box = input({ placeholder: "name@example.com or @example.com", id: `${which}Entry` });
    const add = async () => { if (await listSender(which, box.value)) redraw(); };
    box.onkeydown = (event) => { if (event.key === "Enter") { event.preventDefault(); add(); } };
    return [el("h4", { textContent: title }), el("p", { className: "small", textContent: note }),
      el("div", { className: "chips" }, ...S.settings[which].map((entry) =>
        btn(`${entry}  ✕`, async () => { if (await listSender(which, entry, false)) redraw(); }, { className: "ghost", title: `Remove ${entry}` }))),
      el("div", { className: "addRow" }, box, btn("Add", add, { className: "ghost" }))];
  };
  const field = select([["from", "Sender"], ["subject", "Subject"], ["to", "Recipient"]], "from", () => {});
  const words = input({ placeholder: "contains…", id: "ruleText" });
  const action = select([["junk", "Move to Junk"], ["archive", "Archive"], ["trash", "Move to Deleted Items"], ["flag", "Flag it"], ["read", "Mark as read"]], "junk", () => {});
  const named = (node, value) => [...node.options].find((o) => o.value === value)?.textContent || value;
  const addRule = async () => {
    if (!words.value.trim()) return toast("Type the words to look for.");
    await setting({ rules: [...S.settings.rules, { field: field.value, text: words.value.trim().slice(0, 200), action: action.value }] });
    redraw();
  };
  return [el("h4", { textContent: "Protection" }),
    ...check("Warn about forged senders, phishing and risky attachments", "scan", "Each message is checked on this PC. Nothing is sent to a checking service."),
    ...check("Move dangerous messages to Junk by themselves", "junkDangerous", "Off by default, because an honest message can sometimes look dangerous."),
    ...check("Always load remote pictures", "images", "Off is safer: pictures from the internet can tell the sender that you opened the message."),
    ...senders("blocked", "Blocked senders", "Their mail goes to Junk Email."),
    ...senders("safe", "Trusted senders", "No warnings about their names and links."),
    el("h4", { textContent: "Filters" }),
    el("p", { className: "small", textContent: "Applied to unread mail arriving in the Inbox, while Dona Mail is open." }),
    ...S.settings.rules.map((rule, i) => el("div", { className: "ruleRow" },
      el("span", { textContent: `${named(field, rule.field)} contains “${rule.text}” → ${named(action, rule.action)}` }),
      btn("✕", async () => { await setting({ rules: S.settings.rules.filter((_, n) => n !== i) }); redraw(); }, { title: "Remove this filter" }))),
    el("div", { className: "addRow" }, field, words, action, btn("Add filter", addRule, { className: "ghost" }))];
}
