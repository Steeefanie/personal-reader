"use strict";
const $ = selector => document.querySelector(selector);
const controls = [
  // key, label, minimum, maximum, default, unit, group, storage scale
  ["gridColumns","书库列数",2,6,0,"","layout"],
  ["titleSize","标题字号",20,44,30,"sp","layout"],
  ["horizontalInset","左右留白",8,36,20,"dp","layout"],
  ["cardRadius","卡片圆角",0,40,24,"dp","layout"],
  ["navigationHeight","导航高度",48,80,56,"dp","layout"],
  ["accentColor","强调色",0,0xffffff,0x007aff,"","layout"],
  ["clearTintAlpha","底色浓度",0,255,153,"","glass"],
  ["refractionPercent","折射强度",0,200,100,"%","glass"],
  ["edgeLightPercent","边缘高光",0,200,100,"%","glass"],
  ["shadowPercent","阴影强度",0,200,100,"%","glass"],
  ["pressLightPercent","按压高光",0,200,100,"%","glass"],
  ["frostOpacityPercent","面板浓度",0,150,100,"%","frost"],
  ["frostBlurQuarterDp","模糊半径",0,100,41,"dp","frost",4],
];
const fresh = () => ({version:3, paper:false, night:false, glass:{}});
const storage = "reader-studio-v1";
function parse(raw) {
  const data = JSON.parse(raw);
  // Older exports kept a separate preset per renderer. Keep the glass values only.
  if (![1,2,3].includes(data?.version) || typeof data.night !== "boolean" ||
      (data.version === 3 && typeof data.paper !== "boolean") ||
      !data.glass || Array.isArray(data.glass) || typeof data.glass !== "object") throw Error();
  const clean = {...fresh(), paper:data.version === 3 && data.paper, night:data.night};
  for (const [key,value] of Object.entries(data.glass)) {
    const spec = controls.find(c => c[0] === key);
    if (!spec || !Number.isInteger(value) || value < spec[2] || value > spec[3]) throw Error();
    clean.glass[key] = value;
  }
  return clean;
}
let state = fresh(), pinned = null, noticeTimer, debounce, pending, syncing = false;
let activePaper = null;
let frameTimer, fetching = false, fastUntil = 0, lastFrame = "", connected = false;
let settledAfter = Infinity, frameStarted = 0, stopped = false;
const screenImage = $("#screen");
try { state = parse(localStorage.getItem(storage)); } catch {}
function notice(text) {
  $("#notice").hidden = false;
  $("#notice").textContent = text;
  clearTimeout(noticeTimer);
  noticeTimer = setTimeout(() => $("#notice").hidden = true, 2600);
}
function status(text, ok) {
  $("#connection").textContent = text;
  $("#connection").dataset.ok = String(ok);
}
function refreshSoon() {
  fastUntil = Date.now() + 1900;
  if (!fetching) { clearTimeout(frameTimer); frameTimer = setTimeout(frame, 45); }
}
async function frame() {
  if (fetching || document.hidden || stopped) return;
  const started = Date.now();
  fetching = true;
  try {
    const response = await fetch("/frame.png");
    if (!response.ok) throw Error();
    const url = URL.createObjectURL(await response.blob());
    const image = new Image();
    image.src = url;
    await image.decode();
    screenImage.src = url;
    if (lastFrame) URL.revokeObjectURL(lastFrame);
    lastFrame = url;
    frameStarted = started;
    screenImage.hidden = false;
    $("#loading").hidden = true;
    if (!connected) status("模拟器已连接",true);
    connected = true;
  } catch {
    connected = false;
    status("连接中断",false);
    $("#loading").hidden = false;
    $("#loading").textContent = "连接中断，请点击下方重开按钮";
    screenImage.hidden = true;
  } finally {
    fetching = false;
    frameTimer = setTimeout(frame, Date.now() < fastUntil ? 16 : 1600);
  }
}
document.addEventListener("visibilitychange", () => { if (!document.hidden) refreshSoon(); });
async function send(action, payload={}) {
  if (["gesture","page","back"].includes(action) && activePaper !== state.paper)
    return notice("请等待版本切换完成，若切换失败请重开图书");
  settledAfter = Infinity;
  if (action === "gesture") refreshSoon();
  const response = await fetch("/control", {
    method:"POST", headers:{"Content-Type":"application/json"}, body:JSON.stringify({action,paper:Number(state.paper),...payload})
  });
  if (!response.ok) throw Error();
  settledAfter = Date.now() + (action === "state" || action === "page" ? 550 : 220);
  refreshSoon();
}
async function sync() {
  if (syncing || !pending) return;
  syncing = true;
  status("应用中…",false);
  try {
    while (pending) {
      const next = pending;
      pending = null;
      if (activePaper !== next.paper) activePaper = null;
      await send("state",{paper:Number(next.paper),values:next.values});
      activePaper = next.paper;
    }
    status("模拟器已连接",true);
  } catch {
    status("参数未应用",false);
    notice("应用失败，请重新打开图书后再试");
  } finally {
    syncing = false;
    if (pending) sync();
  }
}
function commit(delay=0) {
  try { localStorage.setItem(storage,JSON.stringify(state)); } catch { notice("当前浏览器无法保存参数"); }
  pending = {paper:state.paper, values:state.paper ? {night:0} : {...state.glass, night:Number(state.night)}};
  clearTimeout(debounce);
  debounce = setTimeout(sync,delay);
}
function resetKey(key) {
  delete state.glass[key];
  render();
  commit();
}
function displayColor(value) { return "#" + value.toString(16).padStart(6,"0"); }
function makeRow(spec) {
  const [key,label,min,max,,unit,group,scale=1] = spec;
  const row = document.createElement("div");
  row.className = "row";
  const title = document.createElement("label");
  title.textContent = label;
  title.htmlFor = key;
  row.append(title);
  function edit(value, delay) {
    if (!Number.isInteger(value) || value < min || value > max) return;
    state.glass[key] = value;
    update();
    commit(delay);
  }
  let input, number, code;
  if (key === "gridColumns") {
    input = document.createElement("select");
    input.add(new Option("自动",0));
    for (let i=min; i<=max; i++) input.add(new Option(i+" 列",i));
    input.onchange = () => input.value === "0" ? resetKey(key) : edit(+input.value,0);
    row.append(input);
  } else if (key === "accentColor") {
    const wrapper = document.createElement("div");
    wrapper.className = "color";
    input = document.createElement("input");
    input.type = "color";
    input.oninput = () => edit(parseInt(input.value.slice(1),16),160);
    code = document.createElement("span");
    wrapper.append(input,code);
    row.append(wrapper);
  } else {
    input = document.createElement("input");
    input.type = "range"; input.min = min/scale; input.max = max/scale; input.step = 1/scale;
    input.oninput = () => edit(Math.round(+input.value*scale),group === "layout" ? 180 : 35);
    input.onchange = () => commit();
    const box = document.createElement("div");
    box.className = "unit";
    number = input.cloneNode();
    number.type = "number"; number.setAttribute("aria-label",label+"数值");
    number.onchange = () => {
      if (number.value === "") return update();
      edit(Math.min(max,Math.max(min,Math.round(+number.value*scale))),0);
    };
    number.onkeydown = event => { if (event.key === "Enter") number.blur(); };
    box.append(number,unit);
    row.append(input,box);
  }
  input.id = key;
  const reset = document.createElement("button");
  reset.title = "恢复"+label;
  reset.setAttribute("aria-label",reset.title);
  reset.innerHTML = '<svg><use href="#reset"/></svg>';
  reset.onclick = () => resetKey(key);
  row.append(reset);
  $("#"+group).append(row);
  function update() {
    let fallback = spec[4];
    if (key === "accentColor" && state.night) fallback = 0x0a84ff;
    const value = state.glass[key] ?? fallback;
    if (code) { input.value = displayColor(value); code.textContent = input.value.toUpperCase(); }
    else { input.value = value/scale; if (number) number.value = value/scale; }
    reset.disabled = !Object.hasOwn(state.glass, key);
  }
  return update;
}
const updates = controls.map(makeRow);
const edition = paper => paper ? "墨水屏" : "标准版";
function render() {
  $("#phone").setAttribute("aria-pressed",!state.paper);
  $("#paper").setAttribute("aria-pressed",state.paper);
  $("main").classList.toggle("paper",state.paper);
  $("aside").hidden = $("#night").hidden = $("#import").hidden = $("#export").hidden = state.paper;
  $("#night").setAttribute("aria-pressed", state.night);
  $("#live").textContent = edition(state.paper) + (pinned ? " · 实时预览" : " · Android 15 · 720 × 1520");
  $("#compare span").textContent = pinned ? "退出对比" : "并排对比";
  $("#screens").classList.toggle("compare",!!pinned);
  $("#pinned").hidden = !pinned;
  updates.forEach(update => update());
}
function switchEdition(paper) {
  if (state.paper === paper) return;
  state.paper = paper;
  render();
  commit();
}
$("#phone").onclick = () => switchEdition(false);
$("#paper").onclick = () => switchEdition(true);
$("#night").onclick = () => { state.night = !state.night; render(); commit(); };
$("#zoom").onclick = () => {
  const zoom = $("#screens").classList.toggle("zoom");
  $("#zoom").setAttribute("aria-pressed", zoom);
  $("#zoom span").textContent = zoom ? "适应" : "放大";
  $("#zoom").title = zoom ? "恢复完整画面" : "放大画面，滚轮上下查看";
};
$("#resetAll").onclick = () => { state.glass = {}; render(); commit(); notice("已恢复默认参数"); };
$("#compare").onclick = () => {
  if (pinned) { pinned = null; render(); return; }
  if (!connected || !screenImage.naturalWidth || pending || syncing || activePaper !== state.paper || frameStarted < settledAfter)
    return notice("正在更新画面，请稍后再固定");
  pinned = structuredClone(state);
  $("#pinned canvas").getContext("2d").drawImage(screenImage,0,0,720,1520);
  $("#pinned span").textContent = edition(pinned.paper) + " · 已固定";
  $("#restore").textContent = pinned.paper ? "恢复版本" : "恢复参数";
  render();
};
$("#restore").onclick = () => {
  if (pinned.paper) state.paper = true;
  else state = structuredClone(pinned);
  render();
  commit();
};
$("#import").onclick = () => $("#file").click();
$("#file").onchange = async event => {
  const file = event.target.files[0];
  if (!file) return;
  try {
    if (file.size > 16384) throw Error();
    state = parse(await file.text()); render(); commit();
  } catch { notice("无法导入，请选择本工具导出的参数 JSON"); }
  event.target.value = "";
};
$("#export").onclick = () => {
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob([JSON.stringify(state,null,2)], {type:"application/json"}));
  link.download = "图书参数-"+new Date().toISOString().replace(/[:.]/g,"-")+".json";
  link.click(); setTimeout(() => URL.revokeObjectURL(link.href),1000);
};
const failed = () => notice("操作失败，请点右下角重开图书");
async function sharing(enabled) {
  const toggle = $("#toggleShare");
  toggle.disabled = true;
  $("#shareStatus").textContent = "";
  try {
    const response = enabled === undefined ? await fetch("/sharing") : await fetch("/control", {
      method:"POST", headers:{"Content-Type":"application/json"}, body:JSON.stringify({action:"share",enabled})
    });
    if (!response.ok) throw Error();
    const {url,supported} = await response.json();
    $("#share").hidden = !supported;
    $("#share").dataset.enabled = String(!!url);
    $("#share span").textContent = url ? "共享中" : "EasyTier";
    $("#shareLink").hidden = !url;
    $("#shareLink a").textContent = url;
    $("#shareLink a").href = url;
    toggle.textContent = url ? "停止共享" : "开启共享";
  } catch {
    $("#shareStatus").textContent = "无法切换共享，请确认 EasyTier 已连接，且虚拟网卡端口可用。";
  } finally { toggle.disabled = false; }
}
$("#share").onclick = () => { $("#sharing").showModal(); sharing(); };
$("#toggleShare").onclick = () => sharing($("#share").dataset.enabled !== "true");
$("#copyLink").onclick = async () => {
  try {
    await navigator.clipboard.writeText($("#shareLink a").textContent);
    $("#shareStatus").textContent = "已复制只读地址";
  } catch { $("#shareStatus").textContent = "请选中上方链接，手动复制地址。"; }
};
sharing();
window.addEventListener("focus", () => { if (!stopped) sharing(); });
document.querySelectorAll("[data-page]").forEach(b => b.onclick = () => send("page",{page:b.dataset.page}).catch(failed));
$("#back").onclick = () => send("back").catch(failed);
$("#stop").onclick = async () => {
  if (!confirm("关闭本地预览服务和本次启动的模拟器？浏览器会保留参数。")) return;
  try {
    await send("stop"); stopped = true; clearTimeout(frameTimer);
    $("#share").hidden = true;
    status("已结束",false);
    $("#device").textContent = "预览已结束";
    document.querySelectorAll("button:not(#export), aside input, select").forEach(el => el.disabled = true);
  } catch { notice("服务已断开"); }
};
$("#open").onclick = async () => {
  $("#open").disabled = true;
  status("重新连接中",false);
  try { await send("open"); commit(); } catch { failed(); }
  finally { $("#open").disabled = false; }
};
const device = $("#device");
let drag, lastWheel = 0;
function position(event) {
  const rect = screenImage.getBoundingClientRect();
  return [[event.clientX-rect.left,rect.width,screenImage.naturalWidth],[event.clientY-rect.top,rect.height,screenImage.naturalHeight]]
    .map(([offset,size,total]) => Math.max(0,Math.min(total-1,Math.round(offset*total/size))));
}
device.onpointerdown = event => {
  if (!connected || event.button !== 0 || !event.isPrimary) return;
  device.setPointerCapture(event.pointerId);
  drag = {from:position(event),start:Date.now()};
};
device.onpointercancel = () => drag = null;
device.onpointerup = event => {
  if (!drag || !event.isPrimary) return;
  const {from,start} = drag, to = position(event), duration = Date.now()-start;
  drag = null;
  const tap = Math.hypot(from[0]-to[0],from[1]-to[1]) < 12 && duration < 450;
  send("gesture",tap ? {from} : {from,to,duration:Math.min(1500,Math.max(90,duration))}).catch(failed);
};
device.onwheel = event => {
  if (!connected || event.ctrlKey || !event.deltaY || $("#screens").classList.contains("zoom")) return;
  event.preventDefault();
  if (Date.now()-lastWheel < 350) return;
  lastWheel = Date.now();
  const y = event.deltaY > 0 ? 1040 : 480;
  send("gesture",{from:[360,y],to:[360,1520-y],duration:320}).catch(failed);
};
render();
commit();
frame();
