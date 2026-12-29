// Points the main button at the right file for this device. Without JavaScript it leads to the full list.
const nav = navigator;
const agent = nav.userAgent;
const button = document.getElementById("get");

function detectSystem() {
  // An iPad says it is a Mac, but a Mac has no touch screen.
  if (/iPhone|iPad|iPod/.test(agent) || (/Macintosh/.test(agent) && nav.maxTouchPoints > 1)) return "ios";
  if (/Android/.test(agent)) return "android";
  if (/Windows/.test(agent)) return "windows";
  if (/Macintosh/.test(agent)) return "mac";
  if (/Linux/.test(agent)) return "linux";
  return null;
}

async function start() {
  const system = detectSystem();
  if (system === "ios") {
    document.getElementById("no-ios").hidden = false;
    button.textContent = button.dataset.all;
    return;
  }
  const row = system && document.querySelector(`[data-os="${system}"]`);
  if (!row) return;
  row.classList.add("yours");
  button.textContent = button.dataset.for.replace("%s", row.querySelector("h3").textContent);
  if (system === "android" || system === "windows") {
    button.href = row.querySelector("a.button").href;
  } else if (system === "mac") {
    // Only some browsers say which chip a Mac has. The others go to the list to choose.
    const { architecture } = (await nav.userAgentData?.getHighEntropyValues?.(["architecture"]).catch(() => null)) ?? {};
    const file = architecture && row.querySelector(`[data-arch="${architecture}"]`);
    if (file) button.href = file.href;
  }
}

start();
