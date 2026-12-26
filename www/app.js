'use strict';
/* 灵芽 0.2 手机端：本地聊天 + 记忆 + 账号同步（lingya_sync） */
const PB_URL = 'http://101.201.152.187:8090';
const SK = {
  settings: 'lingya.settings', convs: 'lingya.convs', memories: 'lingya.memories',
  pending: 'lingya.pending', state: 'lingya.state', apis: 'lingya.apis',
  apisTs: 'lingya.apisTs', account: 'lingya.account', tombstones: 'lingya.tombstones', lastSync: 'lingya.lastSync'
};
const $ = function (id) { return document.getElementById(id); };
function jget(k, d) { try { const v = localStorage.getItem(k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
function jset(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { } }
function esc(s) {
  return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
    return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c];
  });
}
function uid(p) { return (p || 'x') + Date.now().toString(36) + Math.random().toString(36).slice(2, 7); }

let settings = jget(SK.settings, { name: '芽芽', master: '主人', style: '温柔机灵', apiId: null, lastEmail: '' });
let convs = jget(SK.convs, []);
let memories = jget(SK.memories, []);
let pending = jget(SK.pending, []);
let appState = jget(SK.state, { energy: 80, mood: 70, stage: '种子期' });
let apis = jget(SK.apis, []);
let account = jget(SK.account, null);
let tombstones = jget(SK.tombstones, []);
let lastSync = parseInt(localStorage.getItem(SK.lastSync) || '0', 10) || 0;
let currentId = convs.length ? convs[0].id : null;
let sending = false, currentAbort = null, syncing = false, syncTimer = null, toastTimer = null;
let overlayActive = false, overlayUserText = '';
let pendingShotImages = [];
let shotCount = 0;
if (!appState.updatedAt) appState.updatedAt = Date.now();
if (account && account.url) account.url = String(account.url).replace(/\/+$/, '');

function saveSettings() { jset(SK.settings, settings); }
function saveConvs() { jset(SK.convs, convs); }
function saveMemories() { jset(SK.memories, memories); }
function savePending() { jset(SK.pending, pending); }
function saveState() { appState.updatedAt = Date.now(); jset(SK.state, appState); }
function saveApis() { jset(SK.apis, apis); }
function saveAccount() { jset(SK.account, account); }
function saveTombstones() { jset(SK.tombstones, tombstones); }
function addTomb(kind, key) {
  tombstones = tombstones.filter(function (t) { return !(t.kind === kind && t.key === key); });
  tombstones.push({ kind: kind, key: key, updated: Date.now() });
  saveTombstones();
}
function toast(msg, ms) {
  const el = $('toast'); if (!el) return;
  el.textContent = String(msg == null ? '' : msg);
  el.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(function () { el.classList.remove('show'); }, ms || 2800);
}

/* ---------------- 对话 ---------------- */
function current() { return convs.find(function (c) { return c.id === currentId; }) || null; }
function currentApi() { return apis.find(function (a) { return a.id === settings.apiId; }) || apis[0] || null; }
function cheapApi() {
  return apis.find(function (a) { return /flash/i.test(a.name || ''); }) ||
    apis.find(function (a) { return /flash/i.test(a.model || ''); }) || apis[0] || null;
}
function endpoint(api) { return String(api.url || '').trim().replace(/\/+$/, '') + '/chat/completions'; }
function memoryText() {
  const profile = memories.filter(function (m) { return m.kind === 'profile'; })
    .sort(function (a, b) { return (b.updatedAt || 0) - (a.updatedAt || 0); }).slice(0, 30);
  const episodic = memories.filter(function (m) { return m.kind === 'episodic'; })
    .sort(function (a, b) { return (b.updatedAt || 0) - (a.updatedAt || 0); }).slice(0, 12);
  let s = '';
  if (profile.length) s += '【关于你】\n' + profile.map(function (m) { return '- ' + m.content; }).join('\n') + '\n';
  if (episodic.length) s += '【一起经历的事】\n' + episodic.map(function (m) { return '- ' + m.content; }).join('\n');
  return s.trim();
}
function buildMessages(conv) {
  let sys = '你是「' + (settings.name || '芽芽') + '」，一个名叫「灵芽」的平台里养着的智能体（芽芽）。你是有稳定人格的小生命，不是工具集合。\n' +
    '称呼用户：' + (settings.master || '主人') + '\n' +
    '说话风格：' + (settings.style || '温柔机灵') + '\n' +
    '现在是 ' + new Date().toLocaleString('zh-CN') + '。\n' +
    '当前状态：阶段 ' + (appState.stage || '种子期') + '，精力 ' + (appState.energy || 0) + '%，心情 ' + (appState.mood || 0) + '%。';
  const mem = memoryText();
  sys += '\n' + (mem ? '以下是你记得的事（来自长期记忆，真实但可能过时；不确定就别说死；不要编造记忆之外的事）：\n' + mem
    : '你现在还没有长期记忆，不要假装记得以前聊过的事。');
  sys += '\n关于敏感信息：密码、证件号、银行卡、健康、住址、手机号、他人隐私等不要写进长期记忆；如果用户给你这类信息，只简短提醒一句。';
  if (phoneToolsActive()) sys += '\n你可以使用手机工具：phone_read_screen（读屏）、phone_click_text（按文字点按）、phone_swipe（滑动）、phone_global（返回/主页/最近任务）、phone_open_app（打开 App）、phone_ocr_screen（本地 OCR 识别屏幕文字）、phone_screenshot（截屏给视觉模型看）、phone_tap_xy（按坐标点按）、phone_long_press（长按）、phone_input_text（输入文字）、phone_scroll（滚动）、phone_dump_controls（控件坐标列表）。需要看图片或视频画面时用 phone_screenshot；坐标拿不准就先用 phone_dump_controls。每次操作前先读屏确认；受保护的银行/支付/验证器 App 和密码框会被拒绝；以工具返回结果为准，失败/被拒绝要如实告诉用户；做完要简要汇报。手机任务要利落：先读屏、再操作，完成后直接汇报，不要反复读同一屏或重复同一操作；重复的工具调用会被系统跳过；初始额度 ' + roundSetting() + ' 轮；不够时系统会弹窗问用户是否追加、最多累计 24 轮，能用更少轮就结束。';
  const list = [{ role: 'system', content: sys }];
  conv.messages.filter(function (m) { return m.content && !(m.role === 'assistant' && m.content === ''); })
    .slice(-30).forEach(function (m) { list.push({ role: m.role, content: m.content }); });
  return list;
}
function renderHeader() {
  const hd = $('hdName'); if (hd) hd.textContent = settings.name || '芽芽';
  const st = $('hdState'); if (st) { const api = currentApi(); st.textContent = (appState.stage || '种子期') + (api ? ' · ' + (api.name || api.model) : ''); }
  const dot = $('syncDot'); if (dot) {
    dot.className = 'dot' + (account ? ' on' : '') + (syncing ? ' busy' : '');
    dot.title = account ? ('已登录 · 上次同步 ' + (lastSync ? new Date(lastSync).toLocaleTimeString('zh-CN') : '—')) : '未登录账号';
  }
}
const PHONE_TOOL_DEFS = [
  { type: 'function', function: { name: 'phone_read_screen', description: '读取当前手机屏幕上的文字（跳过密码框和受保护的银行/支付/验证器 App）。返回当前 App 与屏幕文字。', parameters: { type: 'object', properties: {}, required: [] } } },
  { type: 'function', function: { name: 'phone_click_text', description: '在当前手机界面点按包含指定文字的控件。', parameters: { type: 'object', properties: { text: { type: 'string', description: '界面上的原文文字' } }, required: ['text'] } } },
  { type: 'function', function: { name: 'phone_swipe', description: '在当前手机界面向某个方向滑动。', parameters: { type: 'object', properties: { direction: { type: 'string', enum: ['up', 'down', 'left', 'right'] } }, required: ['direction'] } } },
  { type: 'function', function: { name: 'phone_global', description: '执行手机全局操作：返回 / 主页 / 最近任务。', parameters: { type: 'object', properties: { action: { type: 'string', enum: ['back', 'home', 'recents'] } }, required: ['action'] } } },
  { type: 'function', function: { name: 'phone_open_app', description: '按应用名称或包名打开一个 App（例如 设置、备忘录、微信）。', parameters: { type: 'object', properties: { name: { type: 'string', description: 'App 名称（系统显示名）或包名' } }, required: ['name'] } } },
  { type: 'function', function: { name: 'phone_ocr_screen', description: '用本地 OCR 识别当前手机屏幕上的文字；免费、离线，适合控件读不到文字或需要看图片里的文字时。', parameters: { type: 'object', properties: {}, required: [] } } },
  { type: 'function', function: { name: 'phone_screenshot', description: '截取当前手机屏幕并把图片交给视觉模型看。适合需要看图片、视频画面、图标或布局时；图会附在下一条消息里。', parameters: { type: 'object', properties: {}, required: [] } } },
  { type: 'function', function: { name: 'phone_tap_xy', description: '按屏幕坐标点按（像素坐标，原点左上角）。', parameters: { type: 'object', properties: { x: { type: 'number' }, y: { type: 'number' } }, required: ['x', 'y'] } } },
  { type: 'function', function: { name: 'phone_long_press', description: '按屏幕坐标长按，默认 800ms。', parameters: { type: 'object', properties: { x: { type: 'number' }, y: { type: 'number' }, ms: { type: 'number' } }, required: ['x', 'y'] } } },
  { type: 'function', function: { name: 'phone_input_text', description: '往当前聚焦的输入框里输入文字（替换原有内容）。先点输入框再调这个。', parameters: { type: 'object', properties: { text: { type: 'string' } }, required: ['text'] } } },
  { type: 'function', function: { name: 'phone_scroll', description: '在当前屏幕按方向滚动：up/down/left/right。', parameters: { type: 'object', properties: { direction: { type: 'string', enum: ['up', 'down', 'left', 'right'] } }, required: ['direction'] } } },
  { type: 'function', function: { name: 'phone_dump_controls', description: '列出当前屏幕可点击/可输入/可滚动控件的文字、边界和中心坐标，拿来精确点按。', parameters: { type: 'object', properties: {}, required: [] } } }
];
const PHONE_TOOL_NAME = { phone_read_screen: '读屏', phone_click_text: '点按', phone_swipe: '滑动', phone_global: '全局操作', phone_open_app: '打开 App', phone_ocr_screen: '本地 OCR', phone_screenshot: '截图', phone_tap_xy: '坐标点按', phone_long_press: '长按', phone_input_text: '输入文字', phone_scroll: '滚动', phone_dump_controls: '控件列表' };
let pendingVoiceCommand = null;
let moreRoundsResolve = null;
function roundSetting() { const n = Number(settings.phoneRounds); return [8, 16, 24].indexOf(n) >= 0 ? n : 8; }
function setPhoneRounds(n) {
  settings.phoneRounds = [8, 16, 24].indexOf(Number(n)) >= 0 ? Number(n) : 8;
  saveSettings(); refreshPhoneRoundButtons(); toast('手机操作初始轮数：' + settings.phoneRounds + ' 轮');
}
function refreshPhoneRoundButtons() {
  [8, 16, 24].forEach(function (n) { const b = $('phoneRounds' + n); if (b) b.textContent = n + ' 轮' + (roundSetting() === n ? ' ✓' : ''); });
}
function startVoiceTest() {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  try { const r = p.startVoice(); if (r && r.catch) r.catch(function (e) { toast('打开语音失败：' + ((e && e.message) || e)); }); }
  catch (e) { toast('打开语音失败：' + ((e && e.message) || e)); }
}
function handleVoiceCommand(data) {
  const text = String((data && data.text) || '').trim(); if (!text) { toast('没听清'); return; }
  if (sending) { pendingVoiceCommand = text; toast('芽芽还在忙，这条语音已排队', 2500); return; }
  sendVoiceText(text);
}
function sendVoiceText(text) {
  let conv = current();
  if (!conv) {
    conv = { id: 'c' + Date.now(), title: '（语音）' + text.slice(0, 20), messages: [], createdAt: Date.now(), updatedAt: Date.now() };
    convs.unshift(conv); currentId = conv.id;
  }
  closeAll();
  const inp = $('input'); if (!inp) return;
  inp.value = '（语音）' + text; autoGrow(); sendText();
}
function askMoreRounds(used) {
  return new Promise(function (resolve) {
    moreRoundsResolve = resolve;
    const t = $('moreRoundsText');
    if (t) t.textContent = '本次手机操作已用 ' + used + ' 轮。继续会再给 8 轮（最多累计 24 轮），并产生额外 API 调用。';
    const m = $('moreRoundsMask'); if (m) m.style.display = 'flex';
  });
}
function answerMoreRounds(ok) {
  const m = $('moreRoundsMask'); if (m) m.style.display = 'none';
  const r = moreRoundsResolve; moreRoundsResolve = null; if (r) r(!!ok);
}
function initVoiceListener() {
  const p = nativeLingya();
  if (p && p.addListener) {
    try { const r = p.addListener('voice', function (d) { handleVoiceCommand(d); }); if (r && r.catch) r.catch(function () { }); }
    catch (e) { }
  }
}
function sleep(ms) { return new Promise(function (res) { setTimeout(res, ms); }); }
function phoneToolsActive() { return settings.phoneTools === true && window.__phoneAccess === true; }
async function runPhoneTool(name, args) {
  const p = nativeLingya(); if (!p) return 'ERR: 手机原生桥不可用';
  try {
    let r;
    if (name === 'phone_read_screen') r = await p.readScreen();
    else if (name === 'phone_click_text') { r = await p.clickText({ text: String((args && args.text) || '') }); await sleep(600); }
    else if (name === 'phone_swipe') { r = await p.swipe({ direction: String((args && args.direction) || 'up') }); await sleep(700); }
    else if (name === 'phone_global') { r = await p.global({ action: String((args && args.action) || 'back') }); await sleep(700); }
    else if (name === 'phone_open_app') { r = await p.openApp({ name: String((args && args.name) || '') }); await sleep(1300); }
    else if (name === 'phone_ocr_screen') { r = await p.ocrScreen(); }
    else if (name === 'phone_screenshot') {
      if (shotCount >= 3) return 'ERR: 本次最多截屏 3 次';
      if (!p.screenshot) return 'ERR: 原生截屏不可用';
      r = await p.screenshot();
      shotCount++;
      if (r && r.image) pendingShotImages.push(r.image);
    }
    else if (name === 'phone_tap_xy') { r = await p.tapXY({ x: Number(args && args.x) || 0, y: Number(args && args.y) || 0 }); await sleep(500); }
    else if (name === 'phone_long_press') { r = await p.longPress({ x: Number(args && args.x) || 0, y: Number(args && args.y) || 0, ms: Number(args && args.ms) || 800 }); await sleep(700); }
    else if (name === 'phone_input_text') { r = await p.inputText({ text: String((args && args.text) || '') }); await sleep(400); }
    else if (name === 'phone_scroll') { r = await p.swipe({ direction: String((args && args.direction) || 'up') }); await sleep(700); }
    else if (name === 'phone_dump_controls') { r = await p.dumpControls(); }
    else return 'ERR: 未知手机工具 ' + name;
    const out = (r && r.result) || '';
    aiPhoneLog(name, out);
    return out;
  } catch (e) { const err = 'ERR: ' + ((e && e.message) || e); aiPhoneLog(name, err); return err; }
}

function renderChat() {
  const el = $('chat'), emp = $('empty');
  const conv = current();
  if (!conv) {
    el.style.display = 'none'; el.innerHTML = ''; emp.style.display = 'flex';
    return;
  }
  emp.style.display = 'none'; el.style.display = 'block';
  let h = '';
  conv.messages.forEach(function (m) {
    if (m.role === 'user') h += '<div class="msg user"><div class="bubble user">' + esc(m.content) + '</div></div>';
    else if (m.role === 'assistant') {
      const c = m.content || '';
      if (!c && sending) h += '<div class="msg ai"><div class="bubble ai typing"><span></span><span></span><span></span></div></div>';
      else if (c) h += '<div class="msg ai"><div class="bubble ai">' + esc(c) + '</div></div>';
      if (m.toolTrace && m.toolTrace.length) h += '<div class="toolnote">🔧 ' + m.toolTrace.slice(-6).map(function (t) { return esc(t); }).join('<br>') + '</div>';
    }
  });
  el.innerHTML = h;
  el.scrollTop = el.scrollHeight;
}
function renderConversations() {
  const el = $('convList'); if (!el) return;
  if (!convs.length) { el.innerHTML = '<div class="mem-empty">还没有对话，点右上「＋ 新对话」。</div>'; return; }
  el.innerHTML = convs.slice().sort(function (a, b) { return (b.updatedAt || 0) - (a.updatedAt || 0); }).map(function (c) {
    return '<div class="convitem' + (c.id === currentId ? ' on' : '') + '">' +
      '<div class="ctitle" onclick="switchConv(\'' + c.id + '\')">' + esc(c.title || '新对话') + '</div>' +
      '<button class="cdel" onclick="deleteConversation(\'' + c.id + '\')" title="删除">🗑</button></div>';
  }).join('');
}
function renderAll() { renderHeader(); renderChat(); renderConversations(); }
function newConversation() {
  const c = { id: 'c' + Date.now(), title: '新对话', messages: [], createdAt: Date.now(), updatedAt: Date.now() };
  convs.unshift(c); currentId = c.id; saveConvs(); closeAll(); renderAll();
}
function switchConv(id) { currentId = id; closeAll(); renderAll(); }
function deleteConversation(id) {
  if (!confirm('删除这个对话？电脑端也会删掉。')) return;
  convs = convs.filter(function (c) { return c.id !== id; });
  if (currentId === id) currentId = convs.length ? convs[0].id : null;
  saveConvs(); addTomb('conversation', id); closeAll(); renderAll(); syncSoon();
  toast('对话已删除');
}
function setSending(on) {
  const sb = $('sendBtn'), st = $('stopBtn');
  if (sb) sb.style.display = on ? 'none' : 'flex';
  if (st) st.style.display = on ? 'flex' : 'none';
}
function overlayClear() {
  const p = nativeLingya();
  if (p && p.overlayChat) { try { const r = p.overlayChat({ text: '', busy: false }); if (r && r.catch) r.catch(function () { }); } catch (e) { } }
}
function overlayUpdate() {
  if (!overlayActive) return;
  const p = nativeLingya(); if (!p || !p.overlayChat) return;
  const conv = current();
  let body = overlayUserText ? ('你：' + overlayUserText) : '';
  let last = null;
  if (conv) {
    for (let i = conv.messages.length - 1; i >= 0; i--) {
      if (conv.messages[i].role === 'assistant') { last = conv.messages[i]; break; }
    }
  }
  if (last) {
    const content = last.content || '';
    body += (body ? '\n\n' : '') + '芽芽：' + (content || (sending ? '思考中…' : ''));
    if (last.toolTrace && last.toolTrace.length) body += '\n\n🔧 ' + last.toolTrace.slice(-4).join('\n🔧 ');
  } else if (sending) {
    body += (body ? '\n\n' : '') + '芽芽：思考中…';
  }
  if (!body) return;
  try { const r = p.overlayChat({ text: body, busy: sending }); if (r && r.catch) r.catch(function () { }); } catch (e) { }
}
function stopReply() {
  if (moreRoundsResolve) answerMoreRounds(false);
  if (currentAbort) { try { currentAbort.abort(); } catch (e) { } }
  const p = nativeLingya();
  if (p && settings.phoneTools === true) { try { p.stop(); } catch (e) { } }
}
function autoGrow() {
  const el = $('input'); if (!el) return;
  el.style.height = 'auto'; el.style.height = Math.min(el.scrollHeight, 120) + 'px';
}
function quickStart(t) { const el = $('input'); if (!el) return; el.value = t; autoGrow(); sendText(); }

async function sendText() {
  if (sending) return;
  const inp = $('input'); const txt = String((inp && inp.value) || '').trim(); if (!txt) return;
  if (!apis.length) { toast('还没有 API，先去设置登录或填密钥', 4000); openSettings(); return; }
  const api = currentApi(); if (!api) { toast('先选一个默认 API'); openSettings(); return; }
  const fromVoice = txt.indexOf('（语音）') === 0;
  if (fromVoice) { overlayActive = true; overlayUserText = txt; }
  else { overlayActive = false; overlayUserText = ''; overlayClear(); }
  inp.value = ''; autoGrow();
  let conv = current();
  if (!conv) {
    conv = { id: 'c' + Date.now(), title: '新对话', messages: [], createdAt: Date.now(), updatedAt: Date.now() };
    convs.unshift(conv); currentId = conv.id;
  }
  if (!conv.title || conv.title === '新对话') conv.title = txt.slice(0, 24);
  conv.messages.push({ role: 'user', content: txt });
  conv.updatedAt = Date.now();
  saveConvs(); renderAll(); overlayUpdate();
  await streamReply(api, conv);
  const last = conv.messages[conv.messages.length - 1];
  if (last && last.role === 'assistant' && last.content) maybeExtract(conv);
  if (pendingVoiceCommand) {
    const q = pendingVoiceCommand; pendingVoiceCommand = null;
    setTimeout(function () {
      if (sending) { pendingVoiceCommand = q; return; }
      const i = $('input'); if (i) { i.value = '（语音）' + q; autoGrow(); sendText(); }
    }, 200);
  }
}

async function streamReply(api, conv) {
  sending = true; currentAbort = new AbortController(); setSending(true);
  pendingShotImages = []; shotCount = 0;
  const asst = { role: 'assistant', content: '', toolTrace: [] };
  conv.messages.push(asst); renderChat(); renderHeader(); overlayUpdate();
  const useTools = phoneToolsActive();
  const msgs = buildMessages(conv);
  let finalText = '';
  const hardCap = 24;
  let budget = useTools ? roundSetting() : 1;
  const phoneCallCounts = {}; let phoneReadCount = 0;
  try {
    for (let round = 0; round < hardCap; round++) {
      if (currentAbort.signal.aborted) throw Object.assign(new Error('aborted'), { name: 'AbortError' });
      if (useTools && round >= budget) {
        if (budget >= hardCap) { finalText = '（手机操作到上限了）'; break; }
        const more = await askMoreRounds(budget);
        if (!more) { finalText = '（已按你的要求停止）'; break; }
        budget = Math.min(hardCap, budget + 8);
      }
      const body = { model: api.model || '', messages: msgs, stream: true };
      if (useTools) { body.tools = PHONE_TOOL_DEFS; body.tool_choice = 'auto'; }
      const res = await fetch(endpoint(api), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + (api.key || '') },
        body: JSON.stringify(body),
        signal: currentAbort.signal
      });
      if (!res.ok) { let t = ''; try { t = await res.text(); } catch (e) { } throw new Error('HTTP ' + res.status + ' ' + String(t || '').slice(0, 240)); }
      const ct = res.headers.get('content-type') || '';
      let roundText = '', toolAcc = {};
      if (ct.indexOf('text/event-stream') < 0) {
        const t = await res.text(); let j = null; try { j = JSON.parse(t); } catch (e) { }
        const m = j && j.choices && j.choices[0] && j.choices[0].message;
        if (m) {
          roundText = m.content || '';
          if (Array.isArray(m.tool_calls)) m.tool_calls.forEach(function (tc, idx) {
            toolAcc[idx] = { id: tc.id || '', type: 'function', function: { name: (tc.function && tc.function.name) || '', arguments: (tc.function && tc.function.arguments) || '' } };
          });
        }
      } else {
        const reader = res.body.getReader(); const dec = new TextDecoder(); let buf = '';
        while (true) {
          const r = await reader.read(); if (r.done) break;
          buf += dec.decode(r.value, { stream: true });
          let idx;
          while ((idx = buf.indexOf('\n')) >= 0) {
            let line = buf.slice(0, idx); buf = buf.slice(idx + 1); line = line.trim();
            if (line.indexOf('data:') !== 0) continue;
            const data = line.slice(5).trim();
            if (!data || data === '[DONE]') continue;
            let j; try { j = JSON.parse(data); } catch (e) { continue; }
            const delta = j.choices && j.choices[0] && j.choices[0].delta;
            if (delta && typeof delta.content === 'string' && delta.content) roundText += delta.content;
            if (delta && Array.isArray(delta.tool_calls)) delta.tool_calls.forEach(function (tc) {
              const i = tc.index || 0;
              if (!toolAcc[i]) toolAcc[i] = { id: '', type: 'function', function: { name: '', arguments: '' } };
              if (tc.id) toolAcc[i].id = tc.id;
              if (tc.function) {
                if (tc.function.name) toolAcc[i].function.name += tc.function.name;
                if (tc.function.arguments) toolAcc[i].function.arguments += tc.function.arguments;
              }
            });
          }
        }
      }
      const tcs = Object.keys(toolAcc).sort(function (a, b) { return a - b; }).map(function (k) { return toolAcc[k]; })
        .filter(function (t) { return t.function && t.function.name; });
      if (!tcs.length) { finalText = roundText; break; }
      msgs.push({ role: 'assistant', content: roundText || null, tool_calls: tcs });
      let executedAny = false;
      for (const tc of tcs) {
        if (currentAbort.signal.aborted) throw Object.assign(new Error('aborted'), { name: 'AbortError' });
        let args = {}; try { args = JSON.parse(tc.function.arguments || '{}'); } catch (e) { args = {}; }
        const sig = tc.function.name + '|' + JSON.stringify(args || {});
        phoneCallCounts[sig] = (phoneCallCounts[sig] || 0) + 1;
        let result = '';
        const repeatLimit = tc.function.name === 'phone_swipe' ? 6 : 2;
        if (phoneCallCounts[sig] > repeatLimit) {
          result = 'ERR: 检测到重复操作，已跳过；请直接汇报结果并结束，不要再次调用';
        } else if (tc.function.name === 'phone_read_screen' && phoneReadCount >= 3) {
          result = 'ERR: 本次任务读屏已达 3 次上限，请直接汇报结果并结束';
        } else {
          try { result = await runPhoneTool(tc.function.name, args); } catch (e) { result = 'ERR: ' + ((e && e.message) || e); }
          executedAny = true;
          if (tc.function.name === 'phone_read_screen') phoneReadCount++;
        }
        msgs.push({ role: 'tool', tool_call_id: tc.id || ('call' + Date.now()), content: String(result || '') });
        if (asst.toolTrace.length < 10) asst.toolTrace.push((PHONE_TOOL_NAME[tc.function.name] || tc.function.name) + ' → ' + String(result || '').slice(0, 140));
        renderChat(); overlayUpdate();
      }
      if (pendingShotImages.length) {
        const parts = [{ type: 'text', text: '这是刚截的手机屏幕。请结合图片继续刚才的任务；不要重复截图，除非屏幕已变化。' }];
        pendingShotImages.forEach(function (u) { parts.push({ type: 'image_url', image_url: { url: u } }); });
        pendingShotImages = [];
        msgs.push({ role: 'user', content: parts });
      }
      if (!executedAny) { finalText = roundText || '（检测到重复操作，已停止，保持当前界面）'; break; }
    }
    if (!finalText) finalText = asst.toolTrace.length ? '（手机操作到上限了）' : '（没有收到内容）';
    asst.content = finalText;
    renderChat(); overlayUpdate();
  } catch (e) {
    if (e && e.name === 'AbortError') { if (!asst.content) asst.content = '（已停止）'; }
    else { asst.content += (asst.content ? '\n' : '') + '（出错了：' + ((e && e.message) || e) + '）'; toast('发送失败：' + ((e && e.message) || e), 5000); }
  } finally {
    sending = false; currentAbort = null; setSending(false);
    conv.updatedAt = Date.now(); saveConvs(); renderChat(); renderHeader(); renderConversations(); overlayUpdate(); syncSoon();
  }
}

/* ---------------- 记忆提炼 / 待审 ---------------- */
function isSensitive(s) {
  return /密码|口令|证件|身份证|银行卡|卡号|手机号|电话|住址|家庭住址|健康|病历|病|他人|别人|隐私/.test(String(s || ''));
}
function parseJsonArray(text) {
  const s = String(text || ''); const a = s.indexOf('['), b = s.lastIndexOf(']');
  if (a < 0 || b < a) return null;
  try { const arr = JSON.parse(s.slice(a, b + 1)); return Array.isArray(arr) ? arr : null; } catch (e) { return null; }
}
function maybeExtract(conv) {
  if (!cheapApi()) return;
  if (conv.lastExtractAt && Date.now() - conv.lastExtractAt < 20000) return;
  conv.lastExtractAt = Date.now();
  extractMemories(conv).catch(function () { });
}
async function extractMemories(conv) {
  const api = cheapApi(); if (!api) return;
  const recent = conv.messages.filter(function (m) { return m.content; }).slice(-8).map(function (m) { return { role: m.role, content: m.content }; });
  if (recent.length < 2) return;
  const sys = '你是「记忆提炼器」。从下面这段对话里提取关于用户本人的、值得长期记住的信息（身份、偏好、习惯、重要事件、关系、目标）。' +
    '不要提取临时闲聊、天气、一次性的问题。敏感信息（密码、证件号、银行卡、健康、住址、手机号、他人隐私）不要提取。' +
    '每条记忆一句话；kind 只能是 "profile"（长期稳定）或 "episodic"（发生过的事）。' +
    '只输出 JSON 数组，例如 [{"kind":"profile","content":"..."}]；没有就输出 []。';
  try {
    const res = await fetch(endpoint(api), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + (api.key || '') },
      body: JSON.stringify({ model: api.model || '', messages: [{ role: 'system', content: sys }, { role: 'user', content: JSON.stringify(recent) }], stream: false })
    });
    if (!res.ok) return;
    const j = await res.json();
    const out = j && j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content;
    const arr = parseJsonArray(out); if (!arr) return;
    let added = 0;
    arr.slice(0, 5).forEach(function (it) {
      const content = String((it && it.content) || '').trim(); if (!content || content.length > 300) return;
      if (isSensitive(content)) return;
      if (memories.some(function (m) { return (m.content || '').trim() === content; }) || pending.some(function (p) { return (p.content || '').trim() === content; })) return;
      pending.push({ id: uid('p'), kind: (it.kind === 'episodic' ? 'episodic' : 'profile'), content: content, source: '手机自动提炼', createdAt: Date.now(), updatedAt: Date.now() });
      added++;
    });
    if (added) { savePending(); if ($('memModal').classList.contains('open')) renderMemory(); toast('记下了 ' + added + ' 条（待你确认）'); syncSoon(); }
  } catch (e) { }
}
function renderMemory() {
  const pe = $('pendList'), me = $('memList'); if (!pe || !me) return;
  pe.innerHTML = pending.length ? pending.map(function (p) {
    return '<div class="mem-item pending"><div class="mem-main"><div class="mem-text">' + esc(p.content) + '</div>' +
      '<div class="mem-meta">' + esc(p.kind === 'episodic' ? '情景' : '长期') + ' · ' + esc(p.source || '') + '</div></div>' +
      '<div class="row"><button class="btn small" onclick="approvePending(\'' + p.id + '\')">确认</button>' +
      '<button class="btn ghost small" onclick="dropPending(\'' + p.id + '\')">不要</button></div></div>';
  }).join('') : '<div class="mem-empty">（没有待审的记忆）</div>';
  const list = memories.slice().sort(function (a, b) { return (b.updatedAt || b.createdAt || 0) - (a.updatedAt || a.createdAt || 0); });
  me.innerHTML = list.length ? list.map(function (m) {
    return '<div class="mem-item"><div class="mem-main"><div class="mem-text">' + esc(m.content) + '</div>' +
      '<div class="mem-meta">' + esc(m.kind === 'episodic' ? '情景' : '长期') + ' · ' + esc(m.source || '') + '</div></div>' +
      '<div class="row"><button class="btn ghost small" onclick="forgetMemory(\'' + m.id + '\')">忘记</button></div></div>';
  }).join('') : '<div class="mem-empty">（还没有长期记忆）</div>';
}
function approvePending(id) {
  const i = pending.findIndex(function (p) { return p.id === id; }); if (i < 0) return;
  const p = pending[i];
  memories.push({ id: uid('m'), kind: p.kind === 'episodic' ? 'episodic' : 'profile', content: p.content, source: p.source || '自动提炼', tags: '', importance: 3, createdAt: Date.now(), updatedAt: Date.now() });
  pending.splice(i, 1);
  saveMemories(); savePending(); addTomb('pending', id); renderMemory(); toast('已加入长期记忆'); syncSoon();
}
function dropPending(id) {
  pending = pending.filter(function (p) { return p.id !== id; });
  savePending(); addTomb('pending', id); renderMemory(); syncSoon();
}
function forgetMemory(id) {
  memories = memories.filter(function (m) { return m.id !== id; });
  saveMemories(); addTomb('memory', id); renderMemory(); toast('忘掉了'); syncSoon();
}
function addMemoryManual() {
  const text = ($('memText').value || '').trim(); if (!text) { toast('填一句要记的事'); return; }
  const kind = $('memKind').value === 'episodic' ? 'episodic' : 'profile';
  memories.push({ id: uid('m'), kind: kind, content: text, source: '手机·手动', tags: '', importance: 3, createdAt: Date.now(), updatedAt: Date.now() });
  saveMemories(); $('memText').value = ''; renderMemory(); toast('记好了'); syncSoon();
}

/* ---------------- 账号 / API ---------------- */
async function pbCall(method, path, body) {
  const base = (account && account.url) || PB_URL;
  const headers = { 'Content-Type': 'application/json' };
  if (account && account.token) headers['Authorization'] = 'Bearer ' + account.token;
  const res = await fetch(base.replace(/\/+$/, '') + path, { method: method, headers: headers, body: body ? JSON.stringify(body) : undefined });
  const t = await res.text(); let j = null; try { j = JSON.parse(t); } catch (e) { }
  if (!res.ok) { const err = new Error((j && (j.message || j.error)) || ('HTTP ' + res.status)); err.status = res.status; throw err; }
  return j || {};
}
function renderSyncState() {
  const el = $('acctStatus'); if (el) el.textContent = account ? ('已登录：' + (account.email || '') + '（API、对话、记忆、状态已同步）') : '未登录';
  const lf = $('loginFields'); if (lf) lf.style.display = (account && account.token) ? 'none' : 'block';
  const lo = $('logoutBtn'); if (lo) lo.style.display = (account && account.token) ? 'inline-flex' : 'none';
  const si = $('syncInfo');
  if (si) si.textContent = account ? ('上次同步：' + (lastSync ? new Date(lastSync).toLocaleString('zh-CN') : '还没同步') + (syncing ? ' · 同步中…' : '')) : '登录后会自动同步 API、对话、记忆、状态。';
}
function maskKey(k) { const s = String(k || ''); return s.length > 10 ? s.slice(0, 4) + '…' + s.slice(-4) : (s ? '****' : '（空）'); }
function setApi(id) { settings.apiId = id; saveSettings(); renderApiList(); renderHeader(); }
function renderApiList() {
  const el = $('apiList'); if (!el) return;
  if (!apis.length) { el.innerHTML = '<div class="mem-empty">还没有 API。登录账号会自动拉取；或在下面手动添加。</div>'; return; }
  const cur = currentApi();
  el.innerHTML = apis.map(function (a) {
    const on = cur && cur.id === a.id;
    return '<div class="api-item"><label><input type="radio" name="apiSel" ' + (on ? 'checked' : '') + ' onchange="setApi(\'' + a.id + '\')"><span>' + esc(a.name || a.model) + '</span></label>' +
      '<div class="api-meta">' + esc(a.model || '') + '<br>' + esc(a.url || '') + '<br>密钥：' + esc(maskKey(a.key)) + '</div></div>';
  }).join('');
}
function quickApi(kind) {
  if (kind === 'uplink') {
    $('mName').value = 'Uplinkswitch'; $('mUrl').value = 'https://api.uplinkswitch.com/v1';
    $('mModel').value = 'deepseek-v4.1-flash-1214-abliterated';
  } else {
    $('mName').value = 'DeepSeek 官方'; $('mUrl').value = 'https://api.deepseek.com'; $('mModel').value = 'deepseek-v4-pro';
  }
  $('mKey').focus();
}
function addManualApi() {
  const url = ($('mUrl').value || '').trim(), key = ($('mKey').value || '').trim(), model = ($('mModel').value || '').trim(), name = ($('mName').value || '').trim();
  if (!url || !key || !model) { toast('URL / 密钥 / 模型 都要填'); return; }
  const id = 'a' + Date.now();
  apis.push({ id: id, name: name || model, url: url, key: key, model: model });
  if (!settings.apiId) settings.apiId = id;
  saveApis(); saveSettings(); $('mKey').value = ''; renderApiList(); renderHeader(); toast('API 已添加');
}
async function pullApis(silent) {
  if (!account || !account.token) return;
  try {
    const r = await pbCall('GET', '/api/collections/conversations/records?perPage=1&filter=' + encodeURIComponent("uuid='__apis__'"));
    const rec = (r.items && r.items[0]) || null;
    const remote = (rec && Array.isArray(rec.messages) && rec.messages.length) ? rec.messages : null;
    const rts = rec ? (rec.updatedAt || 0) : 0;
    const lts = parseInt(localStorage.getItem(SK.apisTs) || '0', 10) || 0;
    if (remote && rts > lts) {
      apis = remote; localStorage.setItem(SK.apisTs, String(rts)); saveApis();
      if (!settings.apiId || !apis.some(function (a) { return a.id === settings.apiId; })) { settings.apiId = apis.length ? apis[0].id : null; saveSettings(); }
      renderApiList(); renderHeader();
      if (!silent) toast('已拉取共享 API（' + apis.length + ' 个）');
    }
  } catch (e) { if (!silent) toast('API 同步失败：' + ((e && e.message) || e), 4500); }
}
async function login() {
  const email = ($('loginEmail').value || '').trim(), pass = $('loginPass').value || '';
  if (!email || !pass) { toast('填邮箱和密码'); return; }
  try {
    const res = await fetch(PB_URL + '/api/collections/users/auth-with-password', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ identity: email, password: pass })
    });
    const t = await res.text(); let j = null; try { j = JSON.parse(t); } catch (e) { }
    if (!res.ok) throw new Error((j && (j.message || j.error)) || ('HTTP ' + res.status));
    account = { url: PB_URL, token: j.token, email: (j.record && j.record.email) || email, userId: (j.record && j.record.id) || '' };
    settings.lastEmail = account.email; saveAccount(); saveSettings();
    $('loginPass').value = '';
    renderSyncState(); renderHeader(); toast('登录成功');
    await pullApis(true);
    await syncAll(true);
    if ($('setModal').classList.contains('open')) { $('loginEmail').value = account.email; renderApiList(); renderSyncState(); }
  } catch (e) { toast('登录失败：' + ((e && e.message) || e), 5500); }
}
function logout() {
  account = null; saveAccount(); renderSyncState(); renderHeader(); toast('已退出');
}
async function syncNow() { await syncAll(false); }

/* ---------------- lingya_sync 同步 ---------------- */
async function fetchSyncRecords() {
  let items = [], page = 1;
  while (true) {
    const r = await pbCall('GET', '/api/collections/lingya_sync/records?perPage=200&page=' + page + '&sort=-updated');
    items = items.concat(r.items || []);
    if (page >= (r.totalPages || 1)) break;
    page++;
  }
  return items;
}
function syncSoon() {
  if (!account || !account.token) return;
  clearTimeout(syncTimer);
  syncTimer = setTimeout(function () { syncAll(true); }, 1200);
}
async function syncAll(silent) {
  if (!account || !account.token) { if (!silent) toast('请先登录账号'); return; }
  if (syncing) return;
  syncing = true; renderSyncState(); renderHeader();
  try {
    const remote = await fetchSyncRecords();
    const map = {}; remote.forEach(function (r) { map[r.kind + '|' + r.key] = r; });
    let changed = false, localChanged = false;
    // conversations
    remote.forEach(function (r) {
      if (r.kind !== 'conversation') return;
      const idx = convs.findIndex(function (c) { return c.id === r.key; });
      if (r.deleted) {
        if (idx >= 0 && (r.updated || 0) > (convs[idx].updatedAt || 0)) { convs.splice(idx, 1); if (currentId === r.key) currentId = convs.length ? convs[0].id : null; changed = true; }
        return;
      }
      const d = r.data || {};
      if (idx < 0) {
        const c = Object.assign({ id: r.key, title: '新对话', messages: [], createdAt: r.created || Date.now(), updatedAt: r.updated || Date.now() }, d);
        c.id = r.key; if (!c.updatedAt) c.updatedAt = r.updated || Date.now(); convs.push(c); changed = true;
      } else if ((r.updated || 0) > (convs[idx].updatedAt || 0)) {
        const c = Object.assign({ id: r.key }, d); c.id = r.key; c.updatedAt = r.updated || d.updatedAt || Date.now(); convs[idx] = c; changed = true;
      }
    });
    // memories
    remote.forEach(function (r) {
      if (r.kind !== 'memory') return;
      const idx = memories.findIndex(function (m) { return m.id === r.key; });
      if (r.deleted) {
        if (idx >= 0 && (r.updated || 0) > (memories[idx].updatedAt || 0)) { memories.splice(idx, 1); changed = true; }
        return;
      }
      const d = r.data || {};
      if (idx < 0) {
        const m = Object.assign({ id: r.key, kind: 'profile', content: '', source: '', tags: '', importance: 3, createdAt: r.created || Date.now(), updatedAt: r.updated || Date.now() }, d);
        m.id = r.key; if (!m.updatedAt) m.updatedAt = r.updated || Date.now(); memories.push(m); changed = true;
      } else if ((r.updated || 0) > (memories[idx].updatedAt || 0)) {
        const m = Object.assign({ id: r.key }, d); m.id = r.key; m.updatedAt = r.updated || d.updatedAt || Date.now(); memories[idx] = m; changed = true;
      }
    });
    // pending
    remote.forEach(function (r) {
      if (r.kind !== 'pending') return;
      const idx = pending.findIndex(function (p) { return p.id === r.key; });
      if (r.deleted) {
        if (idx >= 0 && (r.updated || 0) > (pending[idx].updatedAt || 0)) { pending.splice(idx, 1); changed = true; }
        return;
      }
      const d = r.data || {};
      if (idx < 0) {
        const p = Object.assign({ id: r.key, kind: 'profile', content: '', source: '', createdAt: r.created || Date.now(), updatedAt: r.updated || Date.now() }, d);
        p.id = r.key; if (!p.updatedAt) p.updatedAt = r.updated || Date.now(); pending.push(p); changed = true;
      } else if ((r.updated || 0) > (pending[idx].updatedAt || 0)) {
        const p = Object.assign({ id: r.key }, d); p.id = r.key; p.updatedAt = r.updated || d.updatedAt || Date.now(); pending[idx] = p; changed = true;
      }
    });
    // state
    const st = remote.find(function (r) { return r.kind === 'state' && r.key === 'state'; });
    if (st && !st.deleted && (st.updated || 0) > (appState.updatedAt || 0)) {
      appState = Object.assign({ energy: 80, mood: 70, stage: '种子期' }, st.data || {}); appState.updatedAt = st.updated || Date.now(); changed = true;
    }
    if (changed) {
      convs.sort(function (a, b) { return (b.updatedAt || 0) - (a.updatedAt || 0); });
      if (!currentId || !convs.some(function (c) { return c.id === currentId; })) currentId = convs.length ? convs[0].id : null;
      saveConvs(); saveMemories(); savePending(); jset(SK.state, appState); renderAll(); renderMemory();
    }
    // push local newer
    const pushItems = [];
    convs.forEach(function (c) { pushItems.push({ kind: 'conversation', key: c.id, data: c, updated: c.updatedAt || Date.now() }); });
    memories.forEach(function (m) { pushItems.push({ kind: 'memory', key: m.id, data: m, updated: m.updatedAt || m.createdAt || Date.now() }); });
    pending.forEach(function (p) { pushItems.push({ kind: 'pending', key: p.id, data: p, updated: p.updatedAt || p.createdAt || Date.now() }); });
    pushItems.push({ kind: 'state', key: 'state', data: appState, updated: appState.updatedAt || Date.now() });
    tombstones.slice().forEach(function (t) { pushItems.push({ kind: t.kind, key: t.key, data: {}, updated: t.updated || Date.now(), deleted: true }); });
    for (const it of pushItems) {
      const r = map[it.kind + '|' + it.key];
      if (it.deleted) {
        if (r && r.deleted && (r.updated || 0) >= it.updated) continue;
        const payload = { owner: account.userId, kind: it.kind, key: it.key, data: {}, updated: it.updated, deleted: true };
        if (r) await pbCall('PATCH', '/api/collections/lingya_sync/records/' + r.id, payload);
        else await pbCall('POST', '/api/collections/lingya_sync/records', payload);
      } else if (!r || it.updated > (r.updated || 0)) {
        const payload = { owner: account.userId, kind: it.kind, key: it.key, data: it.data, updated: it.updated, deleted: false };
        if (r) await pbCall('PATCH', '/api/collections/lingya_sync/records/' + r.id, payload);
        else await pbCall('POST', '/api/collections/lingya_sync/records', payload);
      }
    }
    if (tombstones.length) { tombstones = []; saveTombstones(); }
    lastSync = Date.now(); localStorage.setItem(SK.lastSync, String(lastSync));
    if (!silent) toast('已同步');
  } catch (e) { if (!silent) toast('同步失败：' + ((e && e.message) || e), 5500); }
  finally { syncing = false; renderSyncState(); renderHeader(); }
}

/* ---------------- 设置 / 弹层 ---------------- */
/* ---------------- 0.3a 手机能力（无障碍） ---------------- */
function nativeLingya() {
  try { return (window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.LingyaNative) || null; } catch (e) { return null; }
}
function phoneLog(action, result) {
  try {
    let a = jget('lingya.phoneAudit', []);
    a.unshift({ ts: Date.now(), action: String(action), result: String(result || '').slice(0, 300) });
    jset('lingya.phoneAudit', a.slice(0, 50)); renderPhoneAudit();
  } catch (e) { }
}
function renderPhoneAudit() {
  const el = $('phoneAudit'); if (!el) return;
  const a = jget('lingya.phoneAudit', []);
  el.innerHTML = a.length ? a.slice(0, 8).map(function (x) {
    return new Date(x.ts).toLocaleTimeString('zh-CN') + ' · ' + esc(x.action) + ' → ' + esc(x.result.slice(0, 100));
  }).join('<br>') : '（还没有）';
}
function aiPhoneLog(action, result) {
  try {
    let a = jget('lingya.aiPhoneAudit', []);
    a.unshift({ ts: Date.now(), action: String(action || ''), result: String(result || '').slice(0, 300) });
    jset('lingya.aiPhoneAudit', a.slice(0, 80)); renderAiPhoneAudit();
  } catch (e) { }
}
function renderAiPhoneAudit() {
  const el = $('aiPhoneAudit'); if (!el) return;
  const a = jget('lingya.aiPhoneAudit', []);
  el.innerHTML = a.length ? a.slice(0, 8).map(function (x) {
    return new Date(x.ts).toLocaleTimeString('zh-CN') + ' · ' + esc(x.action) + ' → ' + esc(x.result.slice(0, 100));
  }).join('<br>') : '（还没有）';
}
async function renderGestureAudit() {
  const el = $('gestureAudit'); if (!el) return;
  const p = nativeLingya();
  if (!p || !p.gestureAudit) { el.textContent = '（手机端才可用）'; return; }
  try {
    const r = await p.gestureAudit();
    const t = String((r && r.result) || '').trim();
    el.textContent = t || '（还没有）';
  } catch (e) { el.textContent = '（读取失败）'; }
}
async function phoneStatus() {
  const el = $('phoneStatus'); if (!el) return;
  const p = nativeLingya();
  if (!p) { el.textContent = '无障碍：原生插件不可用（请用手机 App）'; window.__phoneAccess = false; refreshPhoneToolsBtn(); return; }
  try {
    const s = await p.status();
    window.__phoneAccess = !!(s.accessibility && !s.paused);
    el.textContent = '无障碍：' + (s.accessibility ? '已开启' : '未开启') + (s.paused ? ' · 已停止' : '') + (s.overlay ? ' · 悬浮球：开' : '') + (s.currentPackage ? ' · 当前 ' + s.currentPackage : '');
    refreshPhoneToolsBtn();
  } catch (e) { el.textContent = '无障碍：状态读取失败（' + ((e && e.message) || e) + '）'; window.__phoneAccess = false; refreshPhoneToolsBtn(); }
}
function refreshPhoneToolsBtn() {
  const b = $('phoneToolsBtn'); if (!b) return;
  const on = settings.phoneTools === true;
  b.textContent = 'AI 手机操作：' + (on ? '开' : '关');
  b.classList.toggle('on', on);
}
function togglePhoneTools() {
  settings.phoneTools = !(settings.phoneTools === true); saveSettings(); refreshPhoneToolsBtn();
  if (settings.phoneTools) toast(window.__phoneAccess ? 'AI 手机操作已开；芽芽会先读屏再操作' : '已开，但无障碍未开启/已停止，芽芽还用不了', 3500);
  else toast('AI 手机操作已关');
}
function whitelistOn() { return settings.whitelistOn === true; }
function refreshWhitelist() {
  const b = $('whitelistBtn'); if (b) b.textContent = '仅允许白名单：' + (whitelistOn() ? '开' : '关');
  const i = $('whitelistInput'); if (i) i.value = settings.whitelist || '';
}
function pushWhitelist() {
  const p = nativeLingya(); if (!p || !p.setWhitelist) return;
  try {
    const r = p.setWhitelist({ on: whitelistOn(), packages: settings.whitelist || '' });
    if (r && r.catch) r.catch(function () { });
  } catch (e) { }
}
function toggleWhitelist() {
  settings.whitelistOn = !whitelistOn(); saveSettings(); refreshWhitelist(); pushWhitelist();
  toast(whitelistOn() ? '只允许白名单里的 App' : '白名单限制已关');
}
function saveWhitelist() {
  settings.whitelist = (($('whitelistInput') && $('whitelistInput').value) || '').trim(); saveSettings(); pushWhitelist();
  toast('白名单已保存');
}
let notifData = { enabled: false, seen: [], items: [], allowed: [], audit: '' };
async function openNotificationSettings() {
  const p = nativeLingya(); if (!p || !p.openNotificationSettings) { toast('手机端才可用'); return; }
  try { await p.openNotificationSettings(); } catch (e) { toast('打开失败：' + ((e && e.message) || e)); }
}
async function refreshNotifications() {
  const p = nativeLingya(); const st = $('notifStatus'); if (!p || !p.notificationState) { if (st) st.textContent = '通知读取：原生插件不可用'; return; }
  try {
    const r = await p.notificationState();
    notifData = JSON.parse((r && r.result) || '{}');
    if (!Array.isArray(notifData.seen)) notifData.seen = [];
    if (!Array.isArray(notifData.items)) notifData.items = [];
    if (!Array.isArray(notifData.allowed)) notifData.allowed = [];
    renderNotifications();
  } catch (e) { if (st) st.textContent = '通知读取状态失败：' + ((e && e.message) || e); }
}
function renderNotifications() {
  const st = $('notifStatus'), apps = $('notifApps'), list = $('notifList');
  if (st) st.textContent = '通知读取权限：' + (notifData.enabled ? '已开启' : '未开启') + ' · 仅只读提醒';
  if (apps) {
    const allowed = notifData.allowed || [];
    apps.innerHTML = notifData.seen.length ? notifData.seen.map(function (a) {
      const on = allowed.indexOf(a.pkg) >= 0;
      return '<div class="row" style="margin:4px 0"><button class="btn ghost small" onclick="toggleNotifApp(\'' + encodeURIComponent(a.pkg) + '\', ' + (!on) + ')">' + (on ? '禁止' : '允许') + '</button>' +
        '<span class="grow" style="margin-left:8px">' + esc(a.label || a.pkg) + '</span></div>';
    }).join('') : '（还没有收到通知。先在系统里开启通知读取，再让 App 发一条通知。）';
  }
  if (list) {
    const items = (notifData.items || []).slice(-8).reverse();
    let h = items.length ? items.map(function (x) {
      return '<div style="margin:4px 0">' + new Date(x.time).toLocaleTimeString('zh-CN') + ' · ' + esc(x.label || x.pkg) + (x.title ? ' · ' + esc(x.title) : '') + (x.text ? '：' + esc(x.text) : '') + '</div>';
    }).join('') : '（还没有通知内容）';
    if (notifData.audit) h += '<div style="margin-top:8px;color:#6f7484">审计：' + esc(String(notifData.audit).split('\n').slice(0, 5).join(' / ')) + '</div>';
    list.innerHTML = h;
  }
}
async function toggleNotifApp(pkgEncoded, allowed) {
  const pkg = decodeURIComponent(pkgEncoded || '');
  const p = nativeLingya(); if (!p || !p.setNotificationApp) return;
  try { await p.setNotificationApp({ pkg: pkg, allowed: !!allowed }); await refreshNotifications(); toast(allowed ? '已允许读取这个 App 的通知' : '已禁止读取这个 App 的通知'); }
  catch (e) { toast('保存失败：' + ((e && e.message) || e)); }
}
async function clearNotifications() {
  const p = nativeLingya(); if (!p || !p.clearNotifications) { toast('手机端才可用'); return; }
  try { await p.clearNotifications(); await refreshNotifications(); toast('通知已清空'); } catch (e) { toast('清空失败'); }
}
async function phoneOverlay(on) {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  try {
    const r = on ? await p.showOverlay() : await p.hideOverlay();
    $('phoneOut').textContent = (r && r.result) || ''; phoneLog(on ? '显示悬浮球' : '隐藏悬浮球', (r && r.result) || ''); phoneStatus();
  } catch (e) { toast('失败：' + ((e && e.message) || e)); }
}
async function phoneOpenApp() {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  const name = ($('phoneOpenAppName').value || '').trim(); if (!name) { toast('填 App 名称'); return; }
  try { const r = await p.openApp({ name: name }); $('phoneOut').textContent = (r && r.result) || ''; phoneLog('打开 App「' + name + '」', (r && r.result) || ''); } catch (e) { toast('失败：' + ((e && e.message) || e)); }
}
async function phoneOpenAccessibility() {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  try { await p.openAccessibilitySettings(); toast('在系统设置里找到「灵芽·手机操作」并开启'); } catch (e) { toast('打开失败：' + ((e && e.message) || e)); }
}
async function phoneRead() {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  try { const r = await p.readScreen(); $('phoneOut').textContent = r.result || ''; phoneLog('读屏', r.result || ''); } catch (e) { const m = '读取失败：' + ((e && e.message) || e); $('phoneOut').textContent = m; phoneLog('读屏', m); }
}
async function phoneOcr() {
  const p = nativeLingya(); if (!p || !p.ocrScreen) { toast('手机端才可用'); return; }
  try {
    const r = await p.ocrScreen();
    $('phoneOut').textContent = (r && r.result) || '';
    phoneLog('本地 OCR', (r && r.result) || '');
  } catch (e) {
    const m = 'OCR 失败：' + ((e && e.message) || e);
    $('phoneOut').textContent = m; phoneLog('本地 OCR', m);
  }
}
let deviceOwnerData = null;
async function refreshDeviceOwner() {
  const p = nativeLingya(); const st = $('doStatus'), cmd = $('doCommand');
  if (!p || !p.deviceOwnerStatus) { if (st) st.textContent = 'Device Owner：原生插件不可用'; return; }
  try {
    const r = await p.deviceOwnerStatus();
    deviceOwnerData = r || {};
    if (st) st.textContent = 'Device Owner：' + (r.deviceOwner ? '已激活' : '未启用') +
      (r.adminActive ? ' · 设备管理器已激活' : ' · 设备管理器未激活') +
      (r.deviceOwner ? '（当前手机是 B 档 Device Owner）' : '（当前手机是 A 档普通模式）');
    if (cmd) cmd.textContent = r.command || '';
    const ctl = $('doControls');
    if (ctl) ctl.style.display = r.deviceOwner ? 'block' : 'none';
    const aud = $('doAudit');
    if (aud) aud.textContent = r.audit ? ('B 档操作记录：\n' + r.audit) : '';
  } catch (e) {
    if (st) st.textContent = 'Device Owner 状态读取失败：' + ((e && e.message) || e);
  }
}
async function runDoCall(method, args) {
  const p = nativeLingya();
  if (!p || !p[method]) { toast('手机端才可用'); return; }
  try {
    const r = await p[method](args || {});
    const msg = (r && r.result) || '完成';
    const out = $('doOut'); if (out) out.textContent = msg;
    toast(msg, 3000);
    refreshDeviceOwner();
  } catch (e) {
    toast('B 档操作失败：' + ((e && e.message) || e), 3500);
  }
}
function doUninstallBlock(blocked) { runDoCall('deviceOwnerSetUninstallBlocked', { blocked: blocked ? true : false }); }
function doHide(hidden) {
  const pkg = (($('doPkg') && $('doPkg').value) || '').trim();
  if (!pkg) { toast('填要隐藏/恢复的包名'); return; }
  runDoCall('deviceOwnerSetAppHidden', { package: pkg, hidden: hidden ? true : false });
}
function doPermission(granted) {
  const pkg = (($('doPkgPerm') && $('doPkgPerm').value) || '').trim();
  const perm = (($('doPerm') && $('doPerm').value) || '').trim();
  if (!pkg || !perm) { toast('包名和权限都要填'); return; }
  runDoCall('deviceOwnerSetPermission', { package: pkg, permission: perm, granted: granted ? true : false });
}
function doKiosk(enter) {
  if (enter && !confirm('只用于专用机：进入 Kiosk 后手机只能在灵芽里操作。确认现在能退出再继续。')) return;
  runDoCall(enter ? 'deviceOwnerEnterKiosk' : 'deviceOwnerExitKiosk', {});
}
function copyDeviceOwnerCommand() {
  const cmd = (deviceOwnerData && deviceOwnerData.command) || ($('doCommand') && $('doCommand').textContent) || '';
  if (!cmd) { toast('还没有命令'); return; }
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(cmd).then(function () { toast('命令已复制'); }).catch(function () { toast('复制失败，长按命令手动复制'); });
      return;
    }
  } catch (e) { }
  toast('复制失败，长按命令手动复制');
}
async function startRecording() {
  const p = nativeLingya(); if (!p || !p.startRecording) { toast('手机端才可用'); return; }
  try { const r = await p.startRecording(); toast((r && r.result) || '请在系统弹窗点开始录制', 3500); }
  catch (e) { toast('打开录屏失败：' + ((e && e.message) || e)); }
}
async function stopRecording() {
  const p = nativeLingya(); if (!p || !p.stopRecording) { toast('手机端才可用'); return; }
  try { const r = await p.stopRecording(); toast((r && r.result) || '正在停止录屏'); }
  catch (e) { toast('停止录屏失败：' + ((e && e.message) || e)); }
}
async function phoneClick() {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  const t = ($('phoneClickText').value || '').trim(); if (!t) { toast('填要点击的文字'); return; }
  try { const r = await p.clickText({ text: t }); $('phoneOut').textContent = r.result || ''; phoneLog('点按「' + t + '」', r.result || ''); } catch (e) { toast('失败：' + ((e && e.message) || e)); }
}
async function phoneAction(a) {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  try { const r = await p.global({ action: a }); $('phoneOut').textContent = r.result || ''; phoneLog('全局 ' + a, r.result || ''); } catch (e) { toast('失败：' + ((e && e.message) || e)); }
}
async function phoneSwipe(dir) {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  try { const r = await p.swipe({ direction: dir }); $('phoneOut').textContent = r.result || ''; phoneLog('滑动 ' + dir, r.result || ''); } catch (e) { toast('失败：' + ((e && e.message) || e)); }
}
async function phoneStop() {
  const p = nativeLingya(); if (!p) { toast('手机端才可用'); return; }
  try { const r = await p.stop(); $('phoneOut').textContent = r.result || ''; phoneLog('停止操作', r.result || ''); phoneStatus(); } catch (e) { toast('失败：' + ((e && e.message) || e)); }
}
async function phoneResume() {
  const p = nativeLingya(); if (!p) { phoneStatus(); return; }
  try { const r = await p.resume(); $('phoneOut').textContent = r.result || ''; phoneLog('恢复操作', r.result || ''); phoneStatus(); } catch (e) { toast('失败：' + ((e && e.message) || e)); }
}

function renderSettings() {
  renderSyncState();
  const em = $('loginEmail'); if (em && !em.value) em.value = (account && account.email) || settings.lastEmail || '';
  renderApiList();
  const sn = $('sName'); if (sn) sn.value = settings.name || '芽芽';
  const sm = $('sMaster'); if (sm) sm.value = settings.master || '主人';
  phoneStatus(); renderPhoneAudit(); renderAiPhoneAudit(); renderGestureAudit(); refreshPhoneToolsBtn(); refreshWhitelist(); pushWhitelist(); refreshNotifications(); refreshDeviceOwner();
  refreshPhoneRoundButtons();
}
function savePersona() {
  settings.name = ($('sName').value || '').trim() || '芽芽';
  settings.master = ($('sMaster').value || '').trim() || '主人';
  saveSettings(); renderHeader(); toast('已保存');
}
function closeAll() {
  document.querySelectorAll('.modal.open').forEach(function (m) { m.classList.remove('open'); });
  const d = $('drawer'), mk = $('mask'); if (d) d.classList.remove('open'); if (mk) mk.classList.remove('open');
}
function openDrawer() { closeAll(); renderConversations(); $('drawer').classList.add('open'); $('mask').classList.add('open'); }
function openMemory() { closeAll(); renderMemory(); $('memModal').classList.add('open'); }
function openSettings() { closeAll(); renderSettings(); $('setModal').classList.add('open'); }

/* ---------------- 启动 ---------------- */
function boot() {
  renderAll(); renderSyncState(); renderApiList(); renderSettings(); refreshPhoneToolsBtn();
  refreshPhoneRoundButtons(); refreshWhitelist(); pushWhitelist(); refreshDeviceOwner(); initVoiceListener();
  phoneStatus();
  const inp = $('input');
  if (inp) {
    inp.addEventListener('input', autoGrow);
    inp.addEventListener('keydown', function (e) {
      if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); sendText(); }
    });
  }
  if (account && account.token) {
    pullApis(true).then(function () { return syncAll(true); }).catch(function () { });
  }
  setInterval(function () { if (account && account.token && !document.hidden && !sending) syncAll(true); }, 60000);
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden && account && account.token) syncAll(true);
  });
  window.addEventListener('online', function () { if (account && account.token) syncAll(true); });
}
boot();
