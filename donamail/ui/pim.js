// Calendar and contacts. Loaded after app.js and uses its helpers.

const EVENT_TYPES = [["meeting", "Meeting"], ["appointment", "Appointment (rendez-vous)"], ["flight", "Flight"], ["booking", "Booking"], ["reminder", "Reminder"], ["other", "Other"]];
const TYPE_MARK = { meeting: "👥", appointment: "📌", flight: "✈", booking: "🏨", reminder: "⏰", other: "•" };
const CAL = { day: new Date(), request: 0 };

const two = (n) => String(n).padStart(2, "0");
const isoDay = (d) => `${d.getFullYear()}-${two(d.getMonth() + 1)}-${two(d.getDate())}`;
const stamp = (d) => `${isoDay(d)}T${two(d.getHours())}:${two(d.getMinutes())}`;
const addDays = (d, n) => new Date(d.getFullYear(), d.getMonth(), d.getDate() + n);
const monday = (d) => addDays(d, -((d.getDay() + 6) % 7));

// "" is the calendar that belongs to no mail account.
const calendars = () => [{ address: "", name: "This PC" }, ...S.accounts];
const calColour = (account) => account ? COLOURS[(S.accounts.findIndex((a) => a.address === account) + 1) % COLOURS.length] : "#616161";
const shown = (event) => !S.settings.calHidden.includes(accountOf(event.account) ? event.account : "");

function chip(event, label) {
  const time = event.allDay ? "" : `${event.start.slice(11)} `;
  const node = el("button", { type: "button", className: "chip", textContent: label || `${time}${TYPE_MARK[event.type]} ${event.title}`,
    title: [event.title, event.allDay ? "All day" : `${event.start.slice(11)}–${event.end.slice(11)}`, event.location].filter(Boolean).join("\n") });
  node.style.setProperty("--c", calColour(accountOf(event.account) ? event.account : ""));
  node.onclick = async (e) => {
    e.stopPropagation();
    try { editEvent(await api("event", event.id)); } catch (error) { fail(error); }
  };
  return node;
}

const onDay = (events, day) => events.filter((e) => e.start.slice(0, 10) <= day && e.end.slice(0, 10) >= day);

function newEvent(start, allDay = false) {
  const from = start || new Date(Math.ceil(Date.now() / 1800000) * 1800000);
  editEvent({ title: "", type: "appointment", account: S.account === ALL ? "" : S.account, allDay,
    start: stamp(from), end: stamp(allDay ? from : new Date(from.getTime() + 3600000)), repeat: "none", interval: 1, until: "", reminder: 15 });
}

async function editEvent(event) {
  const text = (value, props = {}) => input({ value: value || "", ...props });
  const area = (value, rows) => el("textarea", { value: value || "", rows });
  const title = text(event.title, { required: true, id: "eventTitle", placeholder: "Add a title" });
  const type = select(EVENT_TYPES, event.type);
  const account = select(calendars().map((c) => [c.address, c.name]), accountOf(event.account) ? event.account : "");
  const allDay = input({ type: "checkbox", checked: event.allDay });
  const start = input({ required: true, id: "eventStart" }), end = input({ required: true, id: "eventEnd" });
  const times = (from, to) => {
    for (const [node, value] of [[start, from], [end, to]]) {
      node.type = allDay.checked ? "date" : "datetime-local";
      node.value = allDay.checked ? value.slice(0, 10) : value.length > 10 ? value : `${value}T09:00`;
    }
  };
  times(event.start, event.end);
  allDay.onchange = () => times(start.value, end.value);
  let length = new Date(event.end) - new Date(event.start);
  start.onchange = () => {                       // moving the start keeps the length
    if (!allDay.checked && start.value) end.value = stamp(new Date(new Date(start.value).getTime() + length));
    else if (end.value < start.value) end.value = start.value;
  };
  end.onchange = () => { length = Math.max(0, new Date(end.value) - new Date(start.value)); };
  const repeat = select([["none", "Does not repeat"], ["daily", "Every day"], ["weekly", "Every week"], ["monthly", "Every month"], ["yearly", "Every year"]], event.repeat || "none");
  const until = text(event.until, { type: "date" });
  const reminder = select([["", "No reminder"], ["0", "At the start"], ["5", "5 minutes before"], ["15", "15 minutes before"], ["30", "30 minutes before"],
    ["60", "1 hour before"], ["180", "3 hours before"], ["1440", "1 day before"], ["10080", "1 week before"]], event.reminder == null ? "" : String(event.reminder));
  const location = text(event.location, { placeholder: "Address, room, airport…" });
  const link = text(event.link, { type: "url", placeholder: "https://… meeting link" });
  const reference = text(event.reference, { placeholder: "Booking or flight number" });
  const attendees = text(event.attendees, { placeholder: "name@example.com, …" });
  suggest(attendees);
  const notes = area(event.notes, 4);

  const open = (url) => api("open_link", url).catch(fail);
  const when = (value) => encodeURIComponent(new Date(value).toISOString());
  const small = (label, run) => btn(label, run, { className: "ghost" });
  const online = el("div", { className: "bar" },
    small("Join", () => (link.value ? open(link.value) : toast("Paste the meeting link first."))),
    small("New Google Meet", () => { open("https://meet.google.com/new"); toast("Copy the Meet link from your browser and paste it here."); }),
    small("New Teams meeting", () => {
      if (!start.value) return;
      open(`https://teams.microsoft.com/l/meeting/new?subject=${encodeURIComponent(title.value)}&startTime=${when(start.value)}&endTime=${when(end.value)}&attendees=${encodeURIComponent(attendees.value.replace(/\s/g, ""))}&content=${encodeURIComponent(notes.value)}`);
      toast("Teams opens with the details filled in. Paste its join link here after saving there.");
    }),
    small("Show on map", () => (location.value ? open(`https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(location.value)}`) : toast("Enter a location first."))));

  let after = null;
  const extra = el("div", { className: "bar" },
    event.id ? small("Send invitation", () => { after = "invite"; $("dialog").querySelector("form").requestSubmit(); }) : null,
    event.id ? btn("Delete", () => { after = "delete"; $("dialog").close(); }, { className: "ghost danger", name: "trash" }) : null);
  const content = [el("div", { className: "form" }, ...formRow("Title", title), ...formRow("Type", type), ...formRow("Calendar", account),
    ...formRow("All day", allDay), ...formRow("Starts", start), ...formRow("Ends", end), ...formRow("Repeat", repeat), ...formRow("Repeat until", until),
    ...formRow("Reminder", reminder), ...formRow("Location", location), ...formRow("Meeting link", link), ...formRow("", online),
    ...formRow("Reference", reference), ...formRow("Guests", attendees), ...formRow("Notes", notes)), extra];

  for (;;) {
    const ok = await modal(event.id ? "Edit event" : "New event", content, { ok: "Save", wide: true });
    try {
      if (after === "delete") {
        if (!confirm(event.repeat !== "none" ? "Delete this event and all its repetitions?" : "Delete this event?")) return;
        await api("delete_event", event.id);
        return drawCalendar();
      }
      if (!ok) return;
      const from = allDay.checked ? `${start.value}T00:00` : start.value, to = allDay.checked ? `${end.value}T00:00` : end.value;
      const saved = await api("save_event", { ...event, title: title.value, type: type.value, account: account.value, allDay: allDay.checked,
        start: from, end: to, repeat: repeat.value, until: until.value, reminder: reminder.value === "" ? null : Number(reminder.value),
        location: location.value, link: link.value.trim(), reference: reference.value, attendees: attendees.value, notes: notes.value });
      event = saved;
      if (after === "invite") {
        if (!saved.attendees.trim()) { toast("Add at least one guest first."); after = null; continue; }
        const from_ = saved.account || S.accounts[0]?.address;
        const draft = await api("invite", saved.id, from_);
        await choose(from_, "Drafts");
        S.draft = draft;
        $("content").classList.add("reading");
        return drawReader();
      }
      CAL.day = new Date(saved.start);
      return drawCalendar();
    } catch (error) {
      toast(error.message);        // the form stays filled in so it can be corrected
      after = null;
    }
  }
}

function layoutDay(events, day) {
  const items = onDay(events, day).filter((e) => !e.allDay).map((e) => {
    const from = e.start.slice(0, 10) < day ? 0 : Number(e.start.slice(11, 13)) * 60 + Number(e.start.slice(14));
    const to = e.end.slice(0, 10) > day ? 1440 : Number(e.end.slice(11, 13)) * 60 + Number(e.end.slice(14));
    return { event: e, from, to: Math.max(to, from + 30) };
  }).sort((a, b) => a.from - b.from);
  // events that overlap share the width of the day
  let group = [], groupEnd = 0;
  const close = () => { const lanes = Math.max(...group.map((i) => i.lane)) + 1; group.forEach((i) => (i.lanes = lanes)); group = []; };
  for (const item of items) {
    if (group.length && item.from >= groupEnd) close();
    let lane = 0;
    while (group.some((o) => o.lane === lane && o.to > item.from)) lane++;
    item.lane = lane;
    group.push(item);
    groupEnd = Math.max(groupEnd, item.to);
  }
  if (group.length) close();
  return items;
}

function monthGrid(events, first) {
  const today = isoDay(new Date());
  const grid = el("div", { className: "month" }, ...["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"].map((d) => el("div", { className: "dow", textContent: d })));
  for (let i = 0; i < 42; i++) {
    const date = addDays(first, i), day = isoDay(date), found = onDay(events, day);
    const cell = el("div", { className: `cell${date.getMonth() === CAL.day.getMonth() ? "" : " other"}${day === today ? " today" : ""}`,
      onclick: () => newEvent(new Date(date.getFullYear(), date.getMonth(), date.getDate(), 9)) },
      el("span", { className: "day", textContent: date.getDate() }), ...found.slice(0, 3).map((e) => chip(e)),
      found.length > 3 ? btn(`+${found.length - 3} more`, (e) => { e.stopPropagation(); CAL.day = date; setting({ calView: "day" }).then(drawCalendar); }, { className: "chip" }) : null);
    grid.append(cell);
  }
  return grid;
}

function timeGrid(events, first, count) {
  const days = Array.from({ length: count }, (_, i) => addDays(first, i)), today = isoDay(new Date());
  const columns = `56px repeat(${count}, minmax(0,1fr))`;
  const head = el("div", { className: "weekHead" }, el("div", {}), ...days.map((date) => el("div", {},
    el("span", { className: `dayHead${isoDay(date) === today ? " today" : ""}`, textContent: date.toLocaleDateString("en-GB", { weekday: "short", day: "numeric" }) }),
    ...onDay(events, isoDay(date)).filter((e) => e.allDay).map((e) => chip(e)))));
  const hours = el("div", { className: "hours" }, el("div", {}, ...Array.from({ length: 24 }, (_, h) => el("div", { className: "hourLabel", textContent: `${two(h)}:00` }))));
  head.style.gridTemplateColumns = hours.style.gridTemplateColumns = columns;
  for (const date of days) {
    const column = el("div", { className: "dayColumn" });
    column.onclick = (event) => {
      const minutes = Math.floor((event.clientY - column.getBoundingClientRect().top) / 24) * 30;
      newEvent(new Date(date.getFullYear(), date.getMonth(), date.getDate(), 0, minutes));
    };
    for (const item of layoutDay(events, isoDay(date))) {
      const node = chip(item.event);
      node.style.cssText += `;top:${item.from * 0.8}px;height:${Math.max(20, (item.to - item.from) * 0.8 - 2)}px;left:${(item.lane / item.lanes) * 100}%;width:${100 / item.lanes - 1}%`;
      column.append(node);
    }
    hours.append(column);
  }
  return el("div", { className: "week" }, head, hours);
}

function agenda(events, first) {
  const box = el("div", { className: "agenda" });
  for (let i = 0; i < 90; i++) {
    const date = addDays(first, i), found = onDay(events, isoDay(date));
    if (!found.length) continue;
    box.append(el("h3", { textContent: date.toLocaleDateString("en-GB", { weekday: "long", day: "numeric", month: "long", year: "numeric" }) }),
      ...found.map((e) => chip(e, `${e.allDay ? "All day" : `${e.start.slice(11)}–${e.end.slice(11)}`}   ${TYPE_MARK[e.type]} ${e.title}${e.location ? `   ·  ${e.location}` : ""}`)));
  }
  if (!box.childNodes.length) box.append(el("div", { className: "empty" }, icon("calendar"), "Nothing planned in the next 90 days"));
  return box;
}

async function drawCalendar() {
  if (S.view !== "calendar") return;
  const request = ++CAL.request, mode = S.settings.calView, day = CAL.day;
  const first = mode === "month" ? monday(new Date(day.getFullYear(), day.getMonth(), 1)) : mode === "week" ? monday(day) : addDays(day, 0);
  const count = { month: 42, week: 7, day: 1, agenda: 90 }[mode];
  let events;
  try { events = (await api("events_between", isoDay(first), isoDay(addDays(first, count - 1)))).filter(shown); }
  catch (error) { return fail(error); }
  if (request !== CAL.request) return;
  const step = (n) => {
    CAL.day = mode === "month" ? new Date(day.getFullYear(), day.getMonth() + n, 1) : addDays(day, n * { week: 7, day: 1, agenda: 30 }[mode]);
    drawCalendar();
  };
  const title = mode === "month" ? day.toLocaleDateString("en-GB", { month: "long", year: "numeric" })
    : mode === "day" ? day.toLocaleDateString("en-GB", { weekday: "long", day: "numeric", month: "long", year: "numeric" })
    : `${first.toLocaleDateString("en-GB", { day: "numeric", month: "short" })} – ${addDays(first, count - 1).toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" })}`;
  const account = select(calendars().map((c) => [c.address, c.name]), "");
  const bar = el("div", { className: "toolbar" },
    btn("New event", () => newEvent(), { name: "plus", className: "primary" }),
    btn("Today", () => { CAL.day = new Date(); drawCalendar(); }, { className: "ghost" }),
    btn("‹", () => step(-1), { title: "Earlier" }), btn("›", () => step(1), { title: "Later" }),
    el("h2", { textContent: title }), el("span", { className: "grow" }),
    el("div", { className: "segment bar" }, ...["month", "week", "day", "agenda"].map((v) =>
      btn(v[0].toUpperCase() + v.slice(1), () => setting({ calView: v }).then(drawCalendar), { className: v === mode ? "on" : "" }))),
    btn("Import", async () => {
      const content = [el("div", { className: "form" }, ...formRow("Into calendar", account))];
      if (!(await modal("Import a calendar file (.ics)", content, { ok: "Choose file" }))) return;
      try {
        const result = await api("import_calendar", account.value);
        if (result) toast(`${result.added} added, ${result.updated} updated, ${result.removed} removed.`);
        drawCalendar();
      } catch (error) { fail(error); }
    }, { className: "ghost" }),
    btn("Export", async () => { try { const path = await api("export_calendar"); if (path) toast(`Saved ${path}`); } catch (error) { fail(error); } }, { className: "ghost" }));

  const hidden = S.settings.calHidden, all = calendars().map((c) => c.address);
  const toggle = (next) => setting({ calHidden: next }).then(drawCalendar);
  const side = el("div", { className: "side" },
    btn("Unified: show all", () => toggle([]), { className: "ghost" }),
    el("p", { className: "small", textContent: "Tick to combine calendars, or click a name to see that one alone." }),
    ...calendars().map((c) => {
      const box = input({ type: "checkbox", checked: !hidden.includes(c.address),
        onchange: () => toggle(box.checked ? hidden.filter((h) => h !== c.address) : [...hidden, c.address]) });
      const dot = el("span", { className: "dot" });
      dot.style.background = calColour(c.address);
      return el("div", { className: "calName" }, box, dot, btn(c.name, () => toggle(all.filter((a) => a !== c.address)), { title: `Only ${c.name}` }));
    }));
  side.hidden = $("calendarView").querySelector(".side")?.hidden || false;
  const view = mode === "month" ? monthGrid(events, first) : mode === "agenda" ? agenda(events, first) : timeGrid(events, first, count);
  const old = $("calendarView").querySelector(".stage"), scroll = old?.dataset.mode === mode ? old.scrollTop : mode === "week" || mode === "day" ? 8 * 48 - 10 : 0;
  const stage = el("div", { className: "stage" }, view);
  stage.dataset.mode = mode;
  $("calendarView").replaceChildren(bar, el("div", { className: "panes" }, side, stage));
  stage.scrollTop = scroll;
}

// ---------- contacts ----------

const PEOPLE = { all: [], chosen: null, find: "" };

async function editContact(person = {}) {
  const field = (value, props = {}) => input({ value: value || "", ...props });
  const name = field(person.name, { id: "contactName" }), emails = field((person.emails || []).join(", "), { id: "contactEmail", placeholder: "One or more, separated by commas" });
  const phone = field(person.phone), company = field(person.company), address = field(person.address), birthday = field(person.birthday, { type: "date" });
  const notes = el("textarea", { value: person.notes || "", rows: 4 });
  const content = [el("div", { className: "form" }, ...formRow("Name", name), ...formRow("Email", emails), ...formRow("Phone", phone),
    ...formRow("Company", company), ...formRow("Address", address), ...formRow("Birthday", birthday), ...formRow("Notes", notes))];
  while (await modal(person.id ? "Edit contact" : "New contact", content, { ok: "Save" })) {
    try {
      const saved = await api("save_contact", { id: person.id, name: name.value, emails: emails.value, phone: phone.value,
        company: company.value, address: address.value, birthday: birthday.value, notes: notes.value });
      PEOPLE.chosen = saved.id;
      loadContacts();
      toast("Contact saved.");
      return drawPeople();
    } catch (error) { toast(error.message); }
  }
}

async function drawPeople() {
  if (S.view !== "people") return;
  try { PEOPLE.all = await api("people"); } catch (error) { return fail(error); }
  const transfer = (label, name) => btn(label, async () => {
    try {
      const result = await api(name);
      if (!result) return;
      toast(name === "import_contacts" ? `${result.added} added, ${result.skipped} already there or empty.` : `Saved ${result}`);
      loadContacts();
      drawPeople();
    } catch (error) { fail(error); }
  }, { className: "ghost" });
  const bar = el("div", { className: "toolbar" }, btn("New contact", () => editContact(), { name: "plus", className: "primary" }),
    el("h2", { textContent: "Contacts" }), el("span", { className: "grow" }),
    transfer("Import (vCard or CSV)", "import_contacts"), transfer("Export", "export_contacts"));
  const list = el("div", { className: "all" }), detail = el("div", { className: "stage detail" });
  const search = input({ type: "search", placeholder: "Search contacts", value: PEOPLE.find, id: "peopleSearch" });
  const show = () => {
    const person = PEOPLE.all.find((p) => p.id === PEOPLE.chosen);
    if (!person) return detail.replaceChildren(el("div", { className: "empty" }, icon("people"), "Select a contact"));
    const row = (label, value) => value ? [el("dt", { textContent: label }), el("dd", { textContent: value })] : [];
    detail.replaceChildren(el("div", { className: "bar" }, avatar(person.name), el("h2", { textContent: person.name })),
      el("div", { className: "bar" },
        person.emails.length ? btn("Send email", async () => { showView("mail"); compose("new", { to: person.emails[0] }); }, { name: "mail", className: "ghost" }) : null,
        btn("Edit", () => editContact(person), { name: "compose", className: "ghost" }),
        btn("Delete", async () => {
          if (!confirm(`Delete ${person.name} from your contacts?`)) return;
          try { await api("delete_contact", person.id); PEOPLE.chosen = null; loadContacts(); drawPeople(); } catch (error) { fail(error); }
        }, { name: "trash", className: "ghost danger" })),
      el("dl", {}, ...row("Email", person.emails.join("\n")), ...row("Phone", person.phone), ...row("Company", person.company),
        ...row("Address", person.address), ...row("Birthday", person.birthday), ...row("Notes", person.notes)));
  };
  const fill = () => {
    const find = PEOPLE.find.toLowerCase();
    const found = PEOPLE.all.filter((p) => `${p.name} ${p.emails.join(" ")} ${p.company} ${p.phone}`.toLowerCase().includes(find));
    list.replaceChildren(...found.map((p) => el("button", { type: "button", className: `person${p.id === PEOPLE.chosen ? " on" : ""}`,
      onclick: () => { PEOPLE.chosen = p.id; fill(); show(); } }, avatar(p.name),
      el("div", {}, el("div", { textContent: p.name }), el("div", { className: "small", textContent: p.emails[0] || p.phone })))));
    if (!found.length) list.append(el("div", { className: "empty", textContent: PEOPLE.all.length ? "No match" : "No contacts yet" }));
  };
  search.oninput = () => { PEOPLE.find = search.value; fill(); };
  fill();
  show();
  $("peopleView").replaceChildren(bar, el("div", { className: "panes" }, el("div", { className: "side people" }, search, list), detail));
}
