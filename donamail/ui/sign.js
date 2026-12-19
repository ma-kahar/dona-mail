// Email signatures: three ready templates filled from a form, a free editor, the HTML code,
// and a notice that can be switched on under the signature. Loaded after extras.js.

const SIGN_TEMPLATES = [["classic", "Classic"], ["modern", "Modern"], ["minimal", "Minimal"]];
const SIGN_FIELDS = [
  ["name", "Full name"], ["title", "Designation"], ["department", "Department"], ["company", "Company"], ["tagline", "Tagline"], ["phone", "Phone"], ["mobile", "Mobile"],
  ["whatsapp", "WhatsApp"], ["email", "Email"], ["website", "Website"], ["address", "Address"],
  ["linkedin", "LinkedIn"], ["facebook", "Facebook"], ["instagram", "Instagram"], ["x", "X (Twitter)"], ["youtube", "YouTube"],
];
// key, name, address used when only a user name is typed
const SOCIAL = [["linkedin", "LinkedIn", "linkedin.com/in/"], ["facebook", "Facebook", "facebook.com/"], ["instagram", "Instagram", "instagram.com/"],
  ["x", "X", "x.com/"], ["youtube", "YouTube", "youtube.com/@"]];
// Icons are drawn on the PC and travel inside the message as small pictures: mail programs do not show SVG.
const GLYPHS = {
  phone: "M5 4h4l2 5-2.500 1.500a11 11 0 005 5L15 13l5 2v4a2 2 0 01-2 2A16 16 0 013 6a2 2 0 012-2z",
  mobile: "M8 3h8a1 1 0 011 1v16a1 1 0 01-1 1H8a1 1 0 01-1-1V4a1 1 0 011-1zM11 18h2",
  whatsapp: "M12 3.500a8.500 8.500 0 00-7.300 12.800L3.500 20.500l4.300-1.100A8.500 8.500 0 1012 3.500zM9 8.500c-.500 3 3.500 7 6.500 6.500l.500-1.500-2.200-1-1 1c-1.200-.500-2.300-1.600-2.800-2.800l1-1-1-2.200z",
  email: "M3.500 6h17v12h-17zM4 7l8 6 8-6",
  website: "M12 3a9 9 0 100 18 9 9 0 000-18zM3 12h18M12 3c3 2.500 3 15.500 0 18M12 3c-3 2.500-3 15.500 0 18",
  address: "M12 21s-7-6.200-7-11.500a7 7 0 0114 0C19 14.800 12 21 12 21zM12 7a2.500 2.500 0 100 5 2.500 2.500 0 000-5z",
  instagram: "M7 4h10a3 3 0 013 3v10a3 3 0 01-3 3H7a3 3 0 01-3-3V7a3 3 0 013-3zM12 8.500a3.500 3.500 0 100 7 3.500 3.500 0 000-7zM17 7h.010",
};
const LETTERS = { linkedin: "in", facebook: "f", x: "X" };
const drawn = {};

function badge(kind, colour) {
  const id = kind + colour;
  if (drawn[id]) return drawn[id];
  const canvas = el("canvas", { width: 48, height: 48 }), c = canvas.getContext("2d");
  c.fillStyle = colour;
  c.beginPath();
  c.arc(24, 24, 24, 0, Math.PI * 2);
  c.fill();
  c.fillStyle = c.strokeStyle = "#fff";
  if (LETTERS[kind]) {
    c.font = `bold ${kind === "facebook" ? 32 : 25}px Segoe UI, Arial`;
    c.textAlign = "center";
    c.textBaseline = "middle";
    c.fillText(LETTERS[kind], 24, kind === "facebook" ? 27 : 25);
  } else if (kind === "youtube") {
    c.fill(new Path2D("M18 14l17 10-17 10z"));
  } else {
    c.translate(9.6, 9.6);
    c.scale(1.2, 1.2);
    c.lineWidth = 1.8;
    c.lineCap = c.lineJoin = "round";
    c.stroke(new Path2D(GLYPHS[kind]));
  }
  return (drawn[id] = canvas.toDataURL("image/png"));
}

// Outlook ignores rounded corners in a message, so the shape is cut into the picture itself.
function shapePhoto(source, shape) {
  return new Promise((done, reject) => {
    const image = new Image();
    image.onload = () => {
      const side = image.width, canvas = el("canvas", { width: side, height: side }), c = canvas.getContext("2d");
      c.beginPath();
      if (shape === "circle") c.arc(side / 2, side / 2, side / 2, 0, Math.PI * 2);
      else c.roundRect(0, 0, side, side, shape === "rounded" ? side * 0.14 : 0);
      c.clip();
      c.drawImage(image, 0, 0);
      done(canvas.toDataURL("image/png"));
    };
    image.onerror = () => reject(new Error("That picture could not be read."));
    image.src = source;
  });
}

const NOTICES = {
  Confidentiality: "CONFIDENTIALITY NOTICE: This email and any attachments are intended only for the person named above and may contain confidential information. If you received it by mistake, please tell the sender and delete it. Do not copy, share or use its contents.",
  "Fraud warning": "WARNING: We never ask for passwords by email, and we do not change our bank details by email. Before any payment, please confirm the details with us by phone.",
  "Virus notice": "Please check attachments for viruses before opening them. We accept no liability for damage caused by any virus sent with this email.",
  Environment: "Please consider the environment before printing this email.",
};

const escapeHtml = (text) => String(text || "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

// "example.com/me" or "me" becomes a full https address
const webAddress = (value, base = "") => {
  const text = value.trim();
  if (/^https?:\/\//i.test(text)) return text;
  return `https://${base && !text.includes("/") && !text.includes(".com") ? base + text.replace(/^@/, "") : text}`;
};

function signatureHtml(data) {
  const colour = /^#[0-9a-f]{6}$/i.test(data.colour || "") ? data.colour : "#0f6cbd";
  const v = (key) => (data[key] || "").trim();
  const e = escapeHtml;
  const words = data.labels === "words";
  const ink = "#1f2933", soft = "#5f6b76";
  const link = (url, text) => `<a href="${e(url)}" style="color:${ink};text-decoration:none">${e(text)}</a>`;
  const digits = (value) => value.replace(/[^+\d]/g, "");
  const contacts = [
    v("phone") && ["phone", "Phone", link(`tel:${digits(v("phone"))}`, v("phone"))],
    v("mobile") && ["mobile", "Mobile", link(`tel:${digits(v("mobile"))}`, v("mobile"))],
    v("whatsapp") && ["whatsapp", "WhatsApp", link(`https://wa.me/${v("whatsapp").replace(/\D/g, "")}`, v("whatsapp"))],
    v("email") && ["email", "Email", link(`mailto:${v("email")}`, v("email"))],
    v("website") && ["website", "Web", link(webAddress(v("website")), v("website").replace(/^https?:\/\//i, "").replace(/\/$/, ""))],
    v("address") && ["address", "Address", e(v("address"))],
  ].filter(Boolean);
  const img = (src, size, alt) => `<img src="${src}" width="${size}" height="${size}" alt="${e(alt)}" style="vertical-align:middle;border:0">`;
  const mark = (kind, label) => (words
    ? `<span style="color:${colour};font-weight:600;font-size:12px">${label}</span>`
    : img(badge(kind, colour), 16, `${label}:`));
  const table = (rows, style = "") => `<table cellpadding="0" cellspacing="0" border="0" style="border-collapse:collapse;${style}">${rows}</table>`;
  const lines = () => table(contacts.map(([kind, label, value]) =>
    `<tr><td valign="middle" style="padding:2px 9px 2px 0">${mark(kind, label)}</td><td valign="middle" style="padding:2px 0">${value}</td></tr>`).join(""));
  const social = SOCIAL.filter(([key]) => v(key)).map(([key, label, base]) => {
    const url = e(webAddress(v(key), base));
    return words ? `<a href="${url}" style="color:${colour};font-weight:600;text-decoration:none">${label}</a>`
      : `<a href="${url}" style="text-decoration:none">${img(badge(key, colour), 22, label)}</a>`;
  }).join(words ? ' <span style="color:#c4cad1">&nbsp;|&nbsp;</span> ' : "&nbsp;&nbsp;");
  const picture = (key) => /^data:image\//.test(data[key] || "");
  const photo = (size) => (picture("photo") ? img(data.photo, size, v("name") || "Photo") : "");
  const logo = picture("logo") ? `<img src="${data.logo}" width="${Number(data.logoWidth) || 120}" alt="${e(v("company") || "Logo")}" style="border:0">` : "";
  const name = (size) => `<div style="font-size:${size}px;font-weight:700;color:${ink};line-height:1.3">${e(v("name"))}</div>`;
  const job = [v("title"), v("department")].filter(Boolean).map(e).join(" · ");
  const company = e(v("company"));
  const tagline = v("tagline") ? `<div style="padding-top:8px;font-style:italic;color:${soft};font-size:12px">${e(v("tagline"))}</div>` : "";
  const start = `<table cellpadding="0" cellspacing="0" border="0" style="border-collapse:collapse;font-family:Segoe UI,Arial,sans-serif;font-size:13px;line-height:1.5;color:${ink}">`;
  const after = (content, padding = 10) => (content ? `<div style="padding-top:${padding}px">${content}</div>` : "");

  if (data.template === "modern") {
    return `${start}<tr>`
      + (picture("photo") ? `<td valign="top" style="padding:0 18px 0 0">${photo(92)}</td>` : "")
      + `<td valign="top">${name(21)}`
      + (job ? `<div style="color:${colour};font-size:11px;font-weight:700;letter-spacing:1.5px;text-transform:uppercase">${job}</div>` : "")
      + (company ? `<div style="color:${soft};font-weight:600">${company}</div>` : "")
      + table(`<tr><td width="42" height="3" bgcolor="${colour}" style="font-size:1px;line-height:3px">&nbsp;</td></tr>`, "margin:9px 0")
      + lines() + after(social) + after(logo, 14) + tagline + `</td></tr></table>`;
  }
  if (data.template === "minimal") {
    // three to a line, so a full set of contacts never runs off the side of a message
    const cells = contacts.map(([kind, label, value]) => `<span style="white-space:nowrap">${mark(kind, label)}&nbsp;${value}</span>`);
    const row = cells.reduce((out, cell, i) => out + (i ? (i % 3 ? "&nbsp;&nbsp;&nbsp;&nbsp;" : "<br>") : "") + cell, "");
    return `${start}<tr><td>`
      + table(`<tr>${picture("photo") ? `<td valign="middle" style="padding:0 12px 0 0">${photo(56)}</td>` : ""}`
        + `<td valign="middle">${name(16)}<div style="color:${soft}">${[job, company].filter(Boolean).join(" · ")}</div></td></tr>`)
      + `<div style="border-top:1px solid ${colour};margin-top:10px;padding-top:9px;line-height:2">${row}</div>`
      + after(social, 9) + after(logo) + tagline + `</td></tr></table>`;
  }
  const side = photo(104) + (photo(104) && logo ? after(logo, 12) : logo);
  return `${start}<tr>`
    + (side ? `<td valign="top" align="center" style="padding:2px 20px 2px 0;border-right:2px solid ${colour}">${side}</td>` : "")
    + `<td valign="top" style="padding:0 0 0 ${side ? 20 : 0}px">${name(19)}`
    + (job ? `<div style="color:${colour};font-weight:600">${job}</div>` : "")
    + (company ? `<div style="color:${soft}">${company}</div>` : "")
    + `<div style="border-top:1px solid #e3e7eb;margin-top:9px;padding-top:7px">${lines()}</div>`
    + after(social) + tagline + `</td></tr></table>`;
}

const noticeHtml = (text) => `<div style="margin-top:12px;padding-top:8px;border-top:1px solid #ccc;font-family:Segoe UI,Arial,sans-serif;font-size:11px;line-height:1.4;color:#777">${escapeHtml(text.trim()).replace(/\n/g, "<br>")}</div>`;

const SIGN = { account: "", mode: "template", step: "style" };
const SIGN_STEPS = [["style", "Style"], ["details", "Details"], ["images", "Photo & logo"], ["social", "Social"]];
const SIGN_MAIN = ["name", "title", "company", "phone", "email", "website"];       // the rest are added when wanted
const SIGN_MORE = ["department", "mobile", "whatsapp", "address", "tagline"];
const SIGN_COLOURS = ["#0f6cbd", "#1f3a5f", "#0b6a0b", "#0e7c7b", "#8764b8", "#c50f1f", "#ca5010", "#394146"];
const SIGN_HINTS = { name: "Jordan Blake", title: "Project Manager", company: "Your company", phone: "+44 20 7946 0000",
  website: "example.com", mobile: "+355 69 000 0000", whatsapp: "+355 69 000 0000", address: "Street, city", department: "Admissions", tagline: "A short line about you" };

// A row of buttons where one is chosen.
function segment(options, value, pick, className = "") {
  const box = el("div", { className: `pills ${className}` });
  box.append(...options.map(([key, label]) => {
    const b = btn(label, () => {
      for (const other of box.children) other.classList.toggle("on", other === b);
      pick(key);
    }, { className: key === value ? "on" : "" });
    b.dataset.key = key;
    return b;
  }));
  return box;
}

function toggle(label, checked, onchange, id = "") {
  return el("label", { className: "switch" }, input({ type: "checkbox", id, checked, onchange: (e) => onchange(e.target.checked) }),
    el("i"), el("span", { textContent: label }));
}

function signatureSettings(redraw) {
  const account = accountOf(SIGN.account) || accountOf(S.account) || S.accounts[0];
  if (!account) return [el("p", { textContent: "Add an account first." })];
  SIGN.account = account.address;
  const save = async (changes) => {
    try {
      await api("save_profile", account.address, changes);
      await loadState();
      return true;
    } catch (error) { fail(error); return false; }
  };
  // what is typed is saved after a short pause, and at once when the page is left
  let waiting = null, timer = 0;
  const flush = async () => {
    clearTimeout(timer);
    const work = waiting;
    waiting = null;
    if (work) await work();
  };
  const soon = (work) => {
    waiting = work;
    clearTimeout(timer);
    timer = setTimeout(flush, 500);
  };
  $("dialog").addEventListener("close", flush, { once: true });
  const notTemplate = { ...account.signatureData, used: "" };

  const bar = el("div", { className: "sigBar" },
    segment([["template", "Design"], ["write", "Write or paste"], ["code", "HTML code"], ["notice", "Notice"]], SIGN.mode,
      async (mode) => { await flush(); SIGN.mode = mode; redraw(); }, "modes"),
    el("span", { className: "grow" }),
    toggle("New mail", account.signatureNew, (on) => save({ signatureNew: on })),
    toggle("Replies", account.signatureReply, (on) => save({ signatureReply: on })));

  const preview = el("div", { className: "sig preview", id: "signaturePreview" });
  const status = el("span", { className: "small sigStatus" });
  const studio = (left, ...right) => el("div", { className: "sigStudio" }, el("div", { className: "sigSide" }, ...left),
    el("div", { className: "sigStage" }, el("div", { className: "sigMail" },
      el("div", { className: "small", textContent: `From: ${account.name} <${account.address}>` }),
      el("p", { textContent: "Kind regards," }), preview), ...right));

  if (SIGN.mode === "write") {
    const editor = el("div", { className: "sig", contentEditable: "true", id: "signature" });
    editor.innerHTML = account.signature;            // cleaned by the engine when it was saved
    const typed = () => soon(() => save({ signature: editor.innerHTML, signatureData: notTemplate }));
    editor.oninput = typed;
    return [bar, el("p", { className: "small", textContent: "Type, or paste a signature copied from a web page or another mail program. It is saved as you go." }),
      editorTools(editor, typed), editor];
  }

  if (SIGN.mode === "code") {
    const code = el("textarea", { id: "signatureCode", value: account.signature, spellcheck: false, placeholder: "Paste your signature's HTML" });
    preview.innerHTML = account.signature;
    code.oninput = () => soon(async () => {
      try { preview.innerHTML = await api("clean_html", code.value); } catch (error) { return fail(error); }
      if (await save({ signature: code.value, signatureData: notTemplate })) status.textContent = "Saved ✓";
    });
    return [bar, studio([code, el("p", { className: "small", textContent: "Use inline styles. Scripts and style sheets are removed." })], status)];
  }

  if (SIGN.mode === "notice") {
    const text = el("textarea", { id: "noticeText", value: account.disclaimer || NOTICES.Confidentiality, rows: 7 });
    const show = () => { preview.innerHTML = account.signature + noticeHtml(text.value); };
    text.oninput = () => { show(); soon(() => save({ disclaimer: text.value })); };
    const ready = segment(Object.keys(NOTICES).map((k) => [k, k]), Object.keys(NOTICES).find((k) => NOTICES[k] === text.value) || "",
      (key) => { text.value = NOTICES[key]; text.oninput(); });
    show();
    return [bar, studio([toggle("Add this notice under my signature", account.disclaimerOn,
      (on) => save(on ? { disclaimer: text.value, disclaimerOn: true } : { disclaimerOn: false }), "noticeOn"),
    el("h4", { textContent: "Ready texts" }), ready, el("h4", { textContent: "Wording" }), text])];
  }

  // ---- the designer
  const data = { template: "classic", colour: S.settings.accent, name: account.name, email: account.address, ...account.signatureData };
  // a signature written by hand is never replaced without being asked
  const mine = !account.signature || data.used === "yes" || (data.used === undefined && account.signature.startsWith("<table"));
  let live = mine;
  const thumbs = el("div", { className: "thumbs" });
  const show = () => {
    preview.innerHTML = signatureHtml(data);
    for (const b of thumbs.children) b.firstChild.innerHTML = signatureHtml({ ...data, template: b.dataset.template, tagline: "", address: "" });
  };
  const apply = async () => {
    status.textContent = "Saving…";
    data.used = "yes";
    if (await save({ signature: signatureHtml(data), signatureData: data })) status.textContent = `Saved ✓ for ${account.address}`;
  };
  const change = () => {
    show();
    if (live) soon(apply);
    else status.textContent = "Not applied yet: your own signature stays until you press the button.";
  };

  const page = el("div", { className: "sigPage" });
  const field = (key) => {
    const label = SIGN_FIELDS.find((f) => f[0] === key)[1];
    const node = input({ id: `sign_${key}`, value: data[key] || "", placeholder: SIGN_HINTS[key] || "", oninput: (e) => { data[key] = e.target.value; change(); } });
    return el("label", { className: `sigField${["address", "tagline"].includes(key) ? " full" : ""}` }, el("span", { textContent: label }), node);
  };
  // fields that are not always needed appear when their chip is pressed
  const optional = (keys, make) => {
    const grid = el("div", { className: "sigGrid" }), chips = el("div", { className: "addChips" });
    for (const key of keys) {
      if ((data[key] || "").trim()) { grid.append(make(key)); continue; }
      const chip = btn(`+ ${SIGN_FIELDS.find((f) => f[0] === key)[1]}`, () => {
        const node = make(key);
        grid.append(node);
        chip.remove();
        node.querySelector("input").focus();
      }, { className: "addChip" });
      chip.dataset.add = key;
      chips.append(chip);
    }
    return [grid, chips];
  };
  const network = (key) => {
    const [, label, base] = SOCIAL.find((n) => n[0] === key);
    const node = input({ id: `sign_${key}`, value: data[key] || "", placeholder: "user name or full address", oninput: (e) => { data[key] = e.target.value; change(); } });
    return el("label", { className: "sigField full social" }, el("img", { src: badge(key, data.colour), alt: label, title: label }),
      el("small", { textContent: base }), node);
  };

  const picture = (key, title, choose, extra) => {
    const thumb = el("div", { className: `drop ${key}` });
    const draw = () => thumb.replaceChildren(data[key] ? el("img", { src: data[key], alt: title }) : el("span", { textContent: "Drop a picture here" }));
    const use = async (source) => { await choose(source); draw(); change(); };
    thumb.ondragover = (event) => { event.preventDefault(); thumb.classList.add("over"); };
    thumb.ondragleave = () => thumb.classList.remove("over");
    thumb.ondrop = (event) => {
      event.preventDefault();
      thumb.classList.remove("over");
      const file = event.dataTransfer.files[0];
      if (!file || !/^image\/(png|jpeg|gif|webp)$/.test(file.type) || file.size > 8e6) return toast("Choose a PNG, JPG, GIF or WebP picture under 8 MB.");
      const reader = new FileReader();
      reader.onload = () => use(reader.result).catch(fail);
      reader.readAsDataURL(file);
    };
    draw();
    return { draw, use, node: el("div", { className: "sigCard" }, thumb, el("div", { className: "sigCardSide" },
      el("strong", { textContent: title }),
      el("div", { className: "bar" },
        btn(`Choose ${key}`, async () => {
          try {
            const picked = await api("pick_image");
            if (picked) await use(picked);
          } catch (error) { fail(error); }
        }, { name: "image", className: "ghost" }),
        btn("Remove", () => { delete data[key]; if (key === "photo") delete data.photoSource; draw(); change(); }, { className: "ghost" })),
      extra)) };
  };

  const steps = {
    style: () => {
      thumbs.replaceChildren(...SIGN_TEMPLATES.map(([template, label]) => {
        const b = el("button", { type: "button", className: data.template === template ? "thumb on" : "thumb", title: label,
          onclick: () => { data.template = template; for (const other of thumbs.children) other.classList.toggle("on", other === b); change(); } },
        el("div", { className: "mini" }), el("span", { textContent: label }));
        b.dataset.template = template;
        return b;
      }));
      const custom = input({ type: "color", value: data.colour, title: "Any colour", oninput: (e) => { data.colour = e.target.value; change(); } });
      const swatches = el("div", { className: "swatches" }, ...SIGN_COLOURS.map((colour) => {
        const b = btn("", () => { data.colour = colour; custom.value = colour; change(); }, { title: colour });
        b.style.background = colour;
        return b;
      }), custom);
      return [el("h4", { textContent: "Layout" }), thumbs, el("h4", { textContent: "Colour" }), swatches,
        el("h4", { textContent: "Contact lines" }), segment([["icons", "Icons"], ["words", "Words"]], data.labels || "icons", (v) => { data.labels = v; change(); })];
    },
    details: () => {
      const main = el("div", { className: "sigGrid" }, ...SIGN_MAIN.map(field));
      return [main, ...optional(SIGN_MORE, field)];
    },
    images: () => {
      const reshape = async () => { if (data.photoSource) data.photo = await shapePhoto(data.photoSource, data.photoShape || "circle"); };
      const shapes = segment([["circle", "Round"], ["rounded", "Rounded"], ["square", "Square"]], data.photoShape || "circle",
        async (v) => { data.photoShape = v; await reshape(); photo.draw(); change(); });
      const photo = picture("photo", "Your photo", async (source) => { data.photoSource = await shrink(source, 208, true); await reshape(); }, shapes);
      const logo = picture("logo", "Company logo", async (source) => { data.logo = await shrink(source, 240, false); },
        segment([["80", "Small"], ["120", "Medium"], ["180", "Large"]], String(data.logoWidth || 120), (v) => { data.logoWidth = Number(v); change(); }));
      return [photo.node, logo.node, account.photo && !data.photo
        ? btn("Use the account picture as my photo", () => photo.use(account.photo).catch(fail), { className: "ghost" }) : null];
    },
    social: () => [el("p", { className: "small", textContent: "Press a network to add it." }), ...optional(SOCIAL.map((n) => n[0]), network)],
  };
  const open = (step) => {
    SIGN.step = step;
    page.replaceChildren(...steps[step]().filter(Boolean));
    show();
  };
  const tabs = segment(SIGN_STEPS, SIGN.step, open, "steps");
  const replace = mine ? null : btn("Use this signature", async () => {
    live = true;
    await apply();
    replace.remove();
  }, { className: "primary" });
  open(SIGN.step);
  if (mine && account.signature) status.textContent = "Changes are saved as you make them.";
  else if (mine) status.textContent = "Start typing: your signature is saved as you go.";
  else status.textContent = "You have your own signature. This design replaces it only if you choose so.";
  return [bar, studio([tabs, page], el("div", { className: "sigFoot" }, status, el("span", { className: "grow" }), replace))];
}
