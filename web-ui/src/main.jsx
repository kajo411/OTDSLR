import React from "react";
import { createRoot } from "react-dom/client";
import Root from "./App.jsx";
import "./style.css";

const container = document.getElementById("root");
if (!container) throw new Error("OTDSLR root element is missing");
try {
  createRoot(container).render(<Root />);
} catch (error) {
  console.error("[OTDSLR:FATAL_RENDER]", error);
  container.innerHTML = '<main class="fatal-screen"><b>OTDSLR</b><p>The editor could not start.</p><button onclick="location.reload()">Reload editor</button></main>';
  try { window.OTDSLR && window.OTDSLR.log && window.OTDSLR.log(String(error && error.stack || error), "FATAL_RENDER_ERROR"); } catch (_) {}
}
