"use strict";
const $ = selector => document.querySelector(selector);
const screens = $("#screens"), live = $("#live"), pinned = $("#pinned canvas");
const connection = $("#connection"), loading = $("#loading");
const pause = $("#pause"), compare = $("#compare"), zoom = $("#zoom");
// Use the page logo without a separate favicon request.
$("#icon").href = URL.createObjectURL(new Blob(
  [new XMLSerializer().serializeToString($("#logo"))], {type:"image/svg+xml"}
));

let paused = false, timer, request, etag, unchanged = 0;
function status(text, online = false) {
  if (connection.textContent !== text) connection.textContent = text;
  connection.classList.toggle("online", online);
}

async function frame() {
  if (document.hidden || paused || request) return;
  const start = performance.now();
  request = new AbortController();
  const timeout = setTimeout(() => request.abort(), 8000);
  let delay = 500;
  try {
    const response = await fetch("/frame.png", {
      headers: etag ? {"If-None-Match":etag} : {},
      cache:"no-store", credentials:"omit", redirect:"error", signal:request.signal
    });
    if (response.status === 304 && etag) {
      if (++unchanged >= 4) delay = 1500;
    } else {
      if (!response.ok) throw Error();
      const blob = await response.blob();
      const image = typeof createImageBitmap === "function" ? await createImageBitmap(blob) : new Image();
      try {
        if (image instanceof HTMLImageElement) {
          image.src = URL.createObjectURL(blob);
          await image.decode();
        }
        if (request.signal.aborted) return;
        live.getContext("2d").drawImage(image, 0, 0, live.width, live.height);
      } finally {
        if (image instanceof HTMLImageElement) URL.revokeObjectURL(image.src);
        else image.close();
      }
      etag = response.headers.get("ETag");
      unchanged = 0;
      if (screens.hidden) {
        screens.hidden = false;
        loading.hidden = true;
        pause.disabled = compare.disabled = zoom.disabled = false;
      }
    }
    status("实时预览", true);
  } catch {
    if (!paused && !document.hidden) {
      status("连接中断，重试中");
      loading.textContent = "暂时无法获取画面，正在重试…";
    }
    delay = 3000;
  } finally {
    clearTimeout(timeout);
    request = null;
    if (!paused && !document.hidden)
      timer = setTimeout(frame, Math.max(150, delay - (performance.now() - start)));
  }
}

function resumeOrStop() {
  clearTimeout(timer);
  if (paused || document.hidden) {
    request?.abort();
  } else {
    status("正在连接");
    unchanged = 0;
    frame();
  }
}
document.addEventListener("visibilitychange", resumeOrStop);
pause.onclick = () => {
  paused = pause.classList.toggle("active");
  $("#pause span").textContent = paused ? "继续" : "暂停";
  if (paused) status("已暂停");
  resumeOrStop();
};
compare.onclick = () => {
  const active = screens.classList.toggle("compare");
  compare.classList.toggle("active", active);
  $("#compare span").textContent = active ? "退出对比" : "固定对比";
  $("#pinned").hidden = !active;
  if (active) pinned.getContext("2d").drawImage(live, 0, 0);
  else pinned.getContext("2d").clearRect(0, 0, pinned.width, pinned.height);
};
zoom.onclick = () => {
  const active = screens.classList.toggle("zoom");
  zoom.classList.toggle("active", active);
  $("#zoom span").textContent = active ? "适应" : "放大";
};
frame();
