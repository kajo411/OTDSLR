import React, { Component, useEffect, useRef, useState } from "react";

const LOOKS = [
  ["Auto", "Reads the scene and chooses a balanced camera profile automatically."], ["Natural", "True-to-life color, gentle contrast, and preserved skin tones."], ["Portrait", "Soft, flattering tones with natural-looking subject separation."],
  ["Night", "Tames bright lights while keeping shadows and night atmosphere."], ["Landscape", "Rich outdoor color with clear detail and balanced greens."], ["Monochrom", "Timeless black and white with controlled tonal contrast."],
  ["CCD", "A nostalgic compact-digital character with crisp color."], ["Flash", "Direct-flash-inspired contrast and bright, lively tones."], ["Y2K", "Playful early-digital color with a warm retro mood."]
];

function log(level, message) {
  const safe = String(message == null ? "" : message).slice(0, 1800);
  try { window.OTDSLR && window.OTDSLR.log && window.OTDSLR.log(safe, level); } catch (_) {}
  if (level.indexOf("ERROR") >= 0) console.error("[OTDSLR]", safe);
}

function GlassButton(props) {
  const move = event => {
    const rect = event.currentTarget.getBoundingClientRect();
    event.currentTarget.style.setProperty("--px", (event.clientX - rect.left) + "px");
    event.currentTarget.style.setProperty("--py", (event.clientY - rect.top) + "px");
  };
  return <button type="button" className={"glass-button " + (props.className || "")} onClick={event => { try { if (window.OTDSLR && typeof window.OTDSLR.haptic === "function") window.OTDSLR.haptic(); } catch (_) {} if (props.onClick) props.onClick(event); }} onPointerMove={move} disabled={props.disabled} aria-label={props["aria-label"]}>{props.children}</button>;
}

function Icon({ name }) {
  const shapes = {
    photo: <><rect x="3" y="3" width="18" height="18" rx="3"/><circle cx="8.5" cy="8.5" r="1.5"/><path d="m21 15-5-5L5 21"/></>,
    sparkle: <><path d="m12 3 1.9 5.8L20 11l-6.1 2.2L12 19l-1.9-5.8L4 11l6.1-2.2L12 3Z"/></>,
    save: <><path d="M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2Z"/><path d="M17 21v-8H7v8M7 3v5h8"/></>,
    close: <path d="m18 6-12 12M6 6l12 12"/>,
    compare: <><path d="M12 3v18M3 7h6M3 7l2-2M3 7l2 2M21 17h-6M21 17l-2-2M21 17l-2 2"/></>,
    check: <path d="m5 12 4 4L19 6"/>
  };
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{shapes[name] || shapes.sparkle}</svg>;
}

class ErrorBoundary extends Component {
  constructor(props) { super(props); this.state = { failed: false }; }
  static getDerivedStateFromError() { return { failed: true }; }
  componentDidCatch(error) { log("FATAL_RENDER_ERROR", error && error.stack || error); }
  render() {
    if (this.state.failed) return <main className="fatal-screen"><b>OTDSLR</b><p>The editor could not render.</p><button onClick={() => location.reload()}>Reload editor</button></main>;
    return this.props.children;
  }
}

function LivePreviewImage({ src }) {
  // Decode off-screen and keep the last complete frame visible until the next is ready.
  const [displayedSrc, setDisplayedSrc] = useState(src);
  useEffect(() => {
    if (!src || src === displayedSrc) return undefined;
    let active = true;
    const decoded = new Image();
    decoded.onload = () => { if (active) setDisplayedSrc(src); };
    decoded.onerror = () => { if (active) log("RELIGHT_IMAGE_DECODE", "Frame decode failed; keeping previous frame"); };
    decoded.src = src;
    return () => { active = false; decoded.onload = null; decoded.onerror = null; };
  }, [src, displayedSrc]);
  return <div className="live-frame-stack"><img className="relight-live-frame" src={displayedSrc} alt="Relight live preview" draggable="false"/></div>;
}

function App() {
  const [tab, setTab] = useState("Edit");
  const [look, setLook] = useState(() => { try { return localStorage.getItem("otdslr.selectedLook") || "Auto"; } catch (_) { return "Auto"; } });
  const [original, setOriginal] = useState("");
  const [edited, setEdited] = useState("");
  const [busy, setBusy] = useState(false);
  const [progress, setProgress] = useState(0);
  const [progressText, setProgressText] = useState("Preparing");
  const [showOriginal, setShowOriginal] = useState(false);
  const [saved, setSaved] = useState(false);
  const [toast, setToast] = useState("");
  const [debugOpen, setDebugOpen] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [glassPulse, setGlassPulse] = useState(0);
  const [debugText, setDebugText] = useState("");
  const [bridgeReady, setBridgeReady] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [relight, setRelight] = useState(0);
  const [relightAnalyzed, setRelightAnalyzed] = useState(false);
  const [relightMask, setRelightMask] = useState("");
  const [relightMaskApplied, setRelightMaskApplied] = useState(false);
  const [relightAnalyzing, setRelightAnalyzing] = useState(false);
  const [lightPoint, setLightPoint] = useState({ x: 50, y: 43 });
  const [softness, setSoftness] = useState(58);
  const [falloff, setFalloff] = useState(54);
  const [ambient, setAmbient] = useState(35);
  const timer = useRef(null);
  const touch = useRef(null);
  const pageSwipe = useRef(null);
  const relightFrame = useRef(null);
  const relightLastSentAt = useRef(0);
  const relightPendingValue = useRef(0);
  const relightValue = useRef(0);
  const relightHapticValue = useRef(0);
  const lookScrollAnchor = useRef(0);
  const hasPhoto = !!original;
  const currentImage = showOriginal || !edited ? original : edited;
  const activeLook = LOOKS.find(item => item[0] === look) || LOOKS[0];

  useEffect(() => { try { localStorage.setItem("otdslr.selectedLook", look); } catch (_) {} }, [look]);

  function pulseHaptic() { try { if (window.OTDSLR && typeof window.OTDSLR.haptic === "function") window.OTDSLR.haptic(); } catch (_) {} }
  function handleLookScroll(event) {
    const position = event.currentTarget.scrollLeft;
    if (Math.abs(position - lookScrollAnchor.current) >= 34) {
      lookScrollAnchor.current = position;
      pulseHaptic();
    }
  }
  function beginPageSwipe(event) {
    if (event.touches.length !== 1 || event.target.closest(".look-carousel, .look-strip, .relight-panel, .relight-slider, input, button, [data-no-tab-swipe]")) { pageSwipe.current = null; return; }
    const t = event.touches[0];
    pageSwipe.current = { x: t.clientX, y: t.clientY, target: event.target };
  }
  function navigateTo(nextTab) {
    if (nextTab === tab) return;
    if (nextTab === "Relight") {
      if (busy) { notify("Wait for the current photo process to finish"); return; }
      cancelRelightPreview();
      native("clearRelightBase");
      setEdited("");
      setRelight(0);
      relightValue.current = 0;
      relightPendingValue.current = 0;
      relightHapticValue.current = 0;
      setShowOriginal(false);
      setSaved(false);
      log("RELIGHT", "Entered Relight with the untouched original photo");
    }
    setTab(nextTab);
  }

  function finishPageSwipe(event) {
    if (!pageSwipe.current || !event.changedTouches.length) return;
    const start = pageSwipe.current; pageSwipe.current = null;
    const t = event.changedTouches[0], dx = t.clientX - start.x, dy = t.clientY - start.y;
    if (Math.abs(dx) < 76 || Math.abs(dx) < Math.abs(dy) * 1.25) return;
    const tabs = ["Edit", "Looks", "Relight", "Export"], index = tabs.indexOf(tab);
    const next = tabs[Math.max(0, Math.min(tabs.length - 1, index + (dx < 0 ? 1 : -1)))];
    if (next !== tab) { pulseHaptic(); navigateTo(next); }
  }

  function notify(message) {
    setToast(message);
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setToast(""), 2600);
  }

  useEffect(() => {
    log("REACT", "Fresh React editor mounted");
    window.otdslr = {
      onNativeReady: () => { setBridgeReady(true); log("BRIDGE", "Native bridge ready"); },
      onBusy: data => setBusy(!!(data && data.busy)),
      onPhotoSelected: data => {
        if (!data || !data.dataUrl) return;
        if (relightFrame.current !== null) cancelAnimationFrame(relightFrame.current); relightFrame.current = null; relightValue.current = 0; setOriginal(data.dataUrl); setEdited(""); setRelight(0); relightValue.current = 0; relightPendingValue.current = 0; relightHapticValue.current = 0; setShowOriginal(false); setSaved(false);
        setRelightAnalyzed(false); setRelightAnalyzing(false); setRelightMask(""); setRelightMaskApplied(false);
        setProgress(0); setZoom(1); notify("Photo loaded");
        log("PHOTO", "Preview received " + data.width + "x" + data.height);
      },
      onRelightPreview: data => { if (data && data.dataUrl) setEdited(data.dataUrl); },
      onRelightAnalyzed: data => { setRelightAnalyzing(false); setRelightAnalyzed(true); setRelightMask(data && data.maskOverlay || ""); setRelightMaskApplied(false); notify(data && data.hasSubjectMask ? "Subject mask ready" : "Lighting analysis ready; subject mask unavailable"); log("RELIGHT_ANALYSIS", "Scene profile ready; subjectMask=" + !!(data && data.hasSubjectMask)); },
      onRelightAnalysisError: data => { setRelightAnalyzing(false); notify(data && data.message || "Photo analysis failed. Previous valid mask retained."); log("RELIGHT_ANALYSIS_ERROR", data && data.message || "Unknown analysis error"); },
      onPhotoApplied: data => {
        if (data && data.dataUrl) setEdited(data.dataUrl);
        setShowOriginal(false); setProgress(1); setProgressText("Complete");
        setSaved(false); if (!data || data.look !== "Dynamic Relight") notify("Your camera look is ready");
        log("PROCESS", "Edited preview received: " + (data && data.look || "unknown"));
      },
      onProgress: data => { setProgress(Math.max(0, Math.min(1, Number(data && data.progress) || 0))); setProgressText(data && data.detail || "Processing"); },
      onSaved: () => { setSaved(true); notify("Saved to Pictures / OTDSLR"); log("SAVE", "Save callback received"); },
      onError: data => { setBusy(false); notify(data && data.message || "Something went wrong"); log("NATIVE_ERROR", data && data.message || "Unknown error"); },
      onPhotoCancelled: () => log("PHOTO", "Picker cancelled")
    };
    window.onerror = (message, source, line, column, error) => log("JS_ERROR", String(message) + " at " + source + ":" + line + ":" + column + " " + (error && error.stack || ""));
    window.onunhandledrejection = event => log("JS_PROMISE_ERROR", event.reason && event.reason.stack || event.reason || "Unknown promise rejection");
    requestAnimationFrame(() => {
      const rect = document.querySelector(".app-shell") && document.querySelector(".app-shell").getBoundingClientRect();
      log("RENDER_DIAGNOSTIC", JSON.stringify({ root: !!document.getElementById("root"), width: rect && rect.width, height: rect && rect.height }));
    });
    try {
      if (window.OTDSLR && window.OTDSLR.reactReady) {
        window.OTDSLR.reactReady();
        setBridgeReady(true);
      } else log("BRIDGE_ERROR", "Android bridge unavailable");
    } catch (error) { log("BRIDGE_ERROR", error && error.stack || error); }
    return () => { delete window.otdslr; window.onerror = null; window.onunhandledrejection = null; if (timer.current) clearTimeout(timer.current); if (relightFrame.current !== null) cancelAnimationFrame(relightFrame.current); };
  }, []);

  function native(method, ...args) {
    const bridge = window.OTDSLR;
    if (!bridge || typeof bridge[method] !== "function") { log("BRIDGE_ERROR", "Missing native method " + method); notify("Photo service is not ready. Reopen the app."); return false; }
    try {
      // Keep the injected Android interface as the method receiver.
      // Haptics are requested explicitly by UI interactions, never as a side
      // effect of every native bridge operation.
      bridge[method](...args);
      return true;
    } catch (error) {
      log("BRIDGE_ERROR", method + ": " + (error && error.stack || error));
      notify("Could not contact photo service");
      return false;
    }
  }

  function choosePhoto() { log("PHOTO", "Choose photo pressed"); native("choosePhoto"); }
  function analyzeRelight() {
    if (!hasPhoto || busy || relightAnalyzing) return;
    setRelightAnalyzing(true);
    setRelightMaskApplied(false);
    log("RELIGHT_ANALYSIS", relightAnalyzed ? "User requested a fresh subject-mask analysis" : "User requested scene and subject analysis");
    if (!native("analyzeRelight")) setRelightAnalyzing(false);
  }
  function applyLook() {
    if (!hasPhoto || busy || edited) return;
    setProgress(0.02); setProgressText("Preparing photo");
    log("PROCESS", "Apply pressed; look=" + look); native("applyPhoto", look);
  }
  function savePhoto() { if (hasPhoto && !busy) { log("SAVE", "Save pressed"); native("savePhoto"); } }
  function queueRelightPreview(value = relightValue.current, previewOnly = true) {
    relightValue.current = value;
    relightPendingValue.current = value;
    if (relightFrame.current !== null) return;
    relightFrame.current = requestAnimationFrame(() => {
      relightFrame.current = null;
      if (hasPhoto && !busy) native("relightPhoto", relightPendingValue.current / 100, previewOnly, lightPoint.x / 100, lightPoint.y / 100, softness / 100, falloff / 100, ambient / 100);
    });
  }
  function handleRelightChange(event) {
    if (!hasPhoto || busy) return;
    const value = Math.round(Number(event.target.value) / 10) * 10;
    relightValue.current = value;
    relightPendingValue.current = value;
    setRelight(value);
    if (Math.abs(value - relightHapticValue.current) >= 8) {
      relightHapticValue.current = value;
      pulseHaptic();
    }
    queueRelightPreview(value, true);
  }
  function finishRelightChange() {
    if (relightFrame.current !== null) cancelAnimationFrame(relightFrame.current);
    relightFrame.current = null;
    if (hasPhoto && !busy) native("relightPhoto", relightValue.current / 100, false, lightPoint.x / 100, lightPoint.y / 100, softness / 100, falloff / 100, ambient / 100);
  }
  function cancelRelightPreview() {
    if (relightFrame.current !== null) cancelAnimationFrame(relightFrame.current);
    relightFrame.current = null;
  }
  function moveLightPoint(event) {
    if (!relightAnalyzed || !hasPhoto || busy) return;
    const rect = event.currentTarget.getBoundingClientRect();
    const x = Math.max(5, Math.min(95, ((event.clientX - rect.left) / rect.width) * 100));
    const y = Math.max(7, Math.min(93, ((event.clientY - rect.top) / rect.height) * 100));
    setLightPoint({ x, y });
    if (Math.abs(x - lightPoint.x) + Math.abs(y - lightPoint.y) > 1.5) {
      if (relightFrame.current !== null) cancelAnimationFrame(relightFrame.current);
      relightFrame.current = requestAnimationFrame(() => {
        relightFrame.current = null;
        if (hasPhoto && !busy) native("relightPhoto", relightValue.current / 100, true, x / 100, y / 100, softness / 100, falloff / 100, ambient / 100);
      });
    }
  }
  function updateAdvanced(setter, value, next = {}) {
    setter(value);
    if (relightFrame.current !== null) cancelAnimationFrame(relightFrame.current);
    relightFrame.current = requestAnimationFrame(() => {
      relightFrame.current = null;
      if (hasPhoto && !busy) native("relightPhoto", relightValue.current / 100, true, next.x ?? lightPoint.x / 100, next.y ?? lightPoint.y / 100, next.softness ?? softness / 100, next.falloff ?? falloff / 100, next.ambient ?? ambient / 100);
    });
  }
  function openDebug() {
    setDebugText(window.OTDSLR && window.OTDSLR.getDebugLog ? window.OTDSLR.getDebugLog() : "Native debug bridge unavailable.");
    setDebugOpen(true);
  }
  function resetPhoto() { cancelRelightPreview(); native("clearRelightBase"); setEdited(""); setRelight(0); relightValue.current = 0; relightPendingValue.current = 0; relightHapticValue.current = 0; setShowOriginal(false); setSaved(false); setProgress(0); notify("Original photo restored"); }
  function selectLook(value) { cancelRelightPreview(); native("clearRelightBase"); setLook(value); setRelight(0); relightValue.current = 0; relightPendingValue.current = 0; relightHapticValue.current = 0; setGlassPulse(current => current + 1); setEdited(""); setShowOriginal(false); setSaved(false); setProgress(0); }
  function touchStart(event) {
    if (event.touches.length === 2) {
      const a = event.touches[0], b = event.touches[1];
      touch.current = { distance: Math.hypot(a.clientX-b.clientX, a.clientY-b.clientY), zoom: zoom };
    }
  }
  function touchMove(event) {
    if (event.touches.length === 2 && touch.current) {
      const a = event.touches[0], b = event.touches[1];
      const distance = Math.hypot(a.clientX-b.clientX, a.clientY-b.clientY);
      setZoom(Math.max(1, Math.min(4, touch.current.zoom * distance / touch.current.distance)));
    }
  }

  return <main className="app-shell">
    <header className="topbar">
      <div className="wordmark">OTD<span>SLR</span><small>PHOTO LAB</small></div>
      <div className="top-actions"><span className={"device-status " + (bridgeReady ? "ready" : "")}><i/>{bridgeReady ? "DEVICE READY" : "CONNECTING"}</span>
        <GlassButton className="icon-button debug-button" onClick={() => setMenuOpen(true)} aria-label="Open features menu">···</GlassButton>
      </div>
    </header>
    <section className="content" key={tab} onTouchStart={beginPageSwipe} onTouchEnd={finishPageSwipe}>
      {tab === "Edit" && <section className="edit-view">
        <div className="intro-row"><div><p className="eyebrow">ONE-TAP PHOTO STUDIO</p><h1>Give every photo<br/><em>a camera's touch.</em></h1></div><div className="version-mark">01 <span>/ 04</span></div></div>
        <div className={"preview-frame " + (hasPhoto ? "has-photo" : "empty-preview")} onTouchStart={touchStart} onTouchMove={touchMove}>
          {currentImage ? <img className="preview-image" src={currentImage} alt="Photo preview" draggable="false" style={{ transform: "scale(" + zoom + ")" }} onDoubleClick={() => setZoom(value => value === 1 ? 2 : 1)}/> :
            <button className="empty-picker" onClick={choosePhoto}><span className="picker-orbit"><Icon name="photo"/></span><strong>Choose a photo</strong><small>JPG · PNG · HEIC</small><span className="picker-foot">YOUR ORIGINAL STAYS UNTOUCHED</span></button>}
          {hasPhoto && <div className="preview-overlay"><span className="photo-state"><i/>{edited && !showOriginal ? "EDITED PREVIEW" : "ORIGINAL PHOTO"}</span><GlassButton className="preview-action" onClick={() => setZoom(1)}>RESET VIEW</GlassButton></div>}
          {hasPhoto && edited && <GlassButton className="compare-button" onClick={() => setShowOriginal(value => !value)}><Icon name="compare"/>{showOriginal ? "SHOW RESULT" : "BEFORE"}</GlassButton>}
          {busy && <div className="processing-shade"><div className="processing-orb"><span/></div><b>Developing your photo</b><small>{progressText}</small></div>}
        </div>
        <div className="look-section">
          <div className="section-label"><div><p className="eyebrow">01 — CAMERA PROFILE</p><h2>Choose your look</h2></div><span>{activeLook[0].toUpperCase()}</span></div>
          <div className="look-strip" data-no-tab-swipe onScroll={handleLookScroll}>{LOOKS.map((item, index) => <GlassButton key={item[0]} className={"look-pill " + (look === item[0] ? "selected glass-selected-" + (glassPulse % 2) : "")} onClick={() => selectLook(item[0])}><span className={"look-dot tone-" + index}/>{item[0] === "Monochrom" ? "Mono" : item[0]}</GlassButton>)}</div>
          <div className="look-caption"><span>{activeLook[1]}</span><span>SUBTLE · NATURAL · DETAIL PRESERVED</span></div>
        </div>
        {busy && <div className="progress-block"><div className="progress-track"><i style={{width: Math.max(2, progress * 100) + "%"}}/></div><div><span>{progressText}</span><b>{Math.round(progress * 100)}%</b></div></div>}
        <div className="primary-actions"><GlassButton className="secondary-action" onClick={choosePhoto}><Icon name="photo"/>{hasPhoto ? "Change photo" : "Choose photo"}</GlassButton><GlassButton className="main-action" onClick={applyLook} disabled={!hasPhoto || busy || !!edited}><Icon name="sparkle"/>{busy ? "Processing…" : edited ? "Look applied" : "Apply look"}</GlassButton></div>
        {edited && <button className="reset-link" onClick={resetPhoto}>Start again with original photo</button>}
      </section>}
      {tab === "Relight" && <section className="relight-view">
        <p className="eyebrow">03 — DYNAMIC LIGHT CONTROL</p>
        <div className="relight-title"><h1>Shape the<br/><em>light.</em></h1><span>RELIGHT</span></div>
        <p className="view-copy">Create the look of a real on-camera DSLR flash: a naturally lit subject, controlled falloff and preserved ambient atmosphere.</p>
        <div className={"preview-frame relight-preview " + (hasPhoto ? "has-photo" : "empty-preview")} onPointerDown={event => { if (event.target.closest("button")) return; event.currentTarget.setPointerCapture(event.pointerId); moveLightPoint(event); }} onPointerMove={event => { if (event.buttons === 1) moveLightPoint(event); }}>
          {currentImage ? <><LivePreviewImage src={currentImage}/>{relightAnalyzed && relightMask && !relightMaskApplied && <><img key={relightMask.slice(-48)} className="relight-mask-overlay" src={relightMask} alt="AI relight guidance mask" draggable="false"/><div className="relight-mask-scanline" aria-hidden="true"/></>}</> :
            <button className="empty-picker" onClick={choosePhoto}><span className="picker-orbit"><Icon name="photo"/></span><strong>Choose a photo</strong><small>JPG · PNG · HEIC</small><span className="picker-foot">YOUR ORIGINAL STAYS UNTOUCHED</span></button>}
          {hasPhoto && relightAnalyzed && <div className="light-position-marker" style={{ left: lightPoint.x + "%", top: lightPoint.y + "%" }}><i/><span>LIGHT</span></div>}
          {hasPhoto && <div className="preview-overlay"><span className="photo-state"><i/>{edited && !showOriginal ? "LIVE RELIGHT PREVIEW" : "ORIGINAL PHOTO"}</span><GlassButton className="preview-action" onClick={() => setShowOriginal(value => !value)}>{showOriginal ? "SHOW RESULT" : "COMPARE"}</GlassButton></div>}
        </div>
        <section className="relight-analysis-card">
          <div className="analysis-copy">
            <span className={"analysis-indicator " + (relightAnalyzed ? "complete" : relightAnalyzing ? "working" : "")}><i/></span>
            <div><b>{relightAnalyzed ? "Scene analysis complete" : relightAnalyzing ? "Analyzing your photo…" : "Analyze photo first"}</b>
              <small>{relightAnalyzing ? (relightAnalyzed ? "Refreshing subject boundaries and exposure map. Previous mask stays visible." : "Detecting subject boundaries, shadows and backlight.") : relightAnalyzed ? (relightMask ? "Colored AI mask marks underlit subject areas and regions already receiving enough light." : "Lighting profile ready. Subject segmentation was unavailable; Relight uses its soft fallback region.") : "We’ll inspect the subject and lighting before enabling DSLR Relight."}</small>
            </div>
          </div>
          <GlassButton className="main-action analysis-button" onClick={analyzeRelight} disabled={!hasPhoto || busy || relightAnalyzing}>
            <Icon name={relightAnalyzing ? "sparkle" : relightAnalyzed ? "refresh" : "photo"}/>{relightAnalyzing ? "Analyzing…" : relightAnalyzed ? "Re-analyze" : "Analyze photo"}
          </GlassButton>
        </section>
        {relightAnalyzed && relightMask && !relightMaskApplied && <div className="relight-mask-legend"><span><i className="mask-need"/>Fill-light zone</span><span><i className="mask-good"/>Light is balanced</span><small>AI SUBJECT MASK</small><GlassButton className="mask-applied-button" onClick={() => { setRelightMaskApplied(true); log("RELIGHT_ANALYSIS", "User accepted mask preview; overlay hidden"); }}><Icon name="check"/>Applied</GlassButton></div>}
        <section className={"relight-panel relight-control-card " + (!relightAnalyzed ? "relight-locked" : "")}>
          <div className="relight-heading"><div><p className="eyebrow">DSLR FILL FLASH</p><h2>Dynamic Relight</h2><small>Natural subject fill · Soft light falloff</small></div><strong>{relight}%</strong></div>
          <div className="relight-scale"><span>0 · Original</span><span>50 · Fill flash</span><span>100 · Max</span></div>
          <input className="relight-slider" type="range" min="0" max="100" step="10" value={relight} onChange={handleRelightChange} onPointerUp={finishRelightChange} onPointerCancel={finishRelightChange} onKeyUp={finishRelightChange} aria-label="Dynamic relight strength" disabled={!hasPhoto || !relightAnalyzed || busy || relightAnalyzing}/>
          <p className="relight-help">{relightAnalyzed ? "Drag the light point over the photo. All changes render from the untouched original." : "Analyze the photo to unlock light positioning and controls."}</p>
        </section>
        <section className={"relight-panel advanced-light-card " + (!relightAnalyzed ? "relight-locked" : "")}>
          <div className="advanced-title"><div><p className="eyebrow">LIGHT CHARACTER</p><h2>Advanced shaping</h2></div><span>LIVE</span></div>
          <label className="advanced-control"><span><b>Softness</b><output>{softness}%</output></span><input type="range" min="0" max="100" value={softness} disabled={!relightAnalyzed || busy} onChange={e => {const v=Number(e.target.value);setSoftness(v);updateAdvanced(setSoftness,v,{softness:v/100});}}/></label>
          <label className="advanced-control"><span><b>Falloff</b><output>{falloff}%</output></span><input type="range" min="0" max="100" value={falloff} disabled={!relightAnalyzed || busy} onChange={e => {const v=Number(e.target.value);setFalloff(v);updateAdvanced(setFalloff,v,{falloff:v/100});}}/></label>
          <label className="advanced-control"><span><b>Ambient balance</b><output>{ambient}%</output></span><input type="range" min="0" max="100" value={ambient} disabled={!relightAnalyzed || busy} onChange={e => {const v=Number(e.target.value);setAmbient(v);updateAdvanced(setAmbient,v,{ambient:v/100});}}/></label>
        </section>
        <div className="relight-footer"><span>{!hasPhoto ? "ADD A PHOTO TO START" : relightAnalyzed ? "LIVE FLASH PREVIEW · ORIGINAL BASE" : "ANALYSIS REQUIRED BEFORE RELIGHT"}</span><GlassButton className="secondary-action" disabled={!hasPhoto || !relightAnalyzed || busy} onClick={() => {setRelight(0);relightValue.current=0;relightPendingValue.current=0;relightHapticValue.current=0;setLightPoint({x:50,y:43});setSoftness(58);setFalloff(54);setAmbient(35);cancelRelightPreview();setShowOriginal(false);if(hasPhoto)native("relightPhoto",0,false,.5,.43,.58,.54,.35);}}>Reset relight</GlassButton></div>
      </section>}
      {tab === "Looks" && <section className="looks-view"><p className="eyebrow">02 — COLOR SCIENCE</p><div className="looks-heading"><h1>Find your<br/><em>signature look.</em></h1><div className="preset-counter" key={glassPulse}><strong>09</strong><span>PRESETS</span></div></div><p className="view-copy">Carefully balanced profiles for real scenes. No heavy filters or artificial skin smoothing.</p><div className="look-carousel" data-no-tab-swipe onScroll={handleLookScroll} aria-label="Camera look presets">{LOOKS.map((item, index) => <GlassButton key={item[0]} className={"catalog-card " + (look === item[0] ? "chosen glass-selected-" + (glassPulse % 2) : "")} onClick={() => {selectLook(item[0]);setTab("Edit");}}><span className={"catalog-swatch tone-" + index}><i/><i/><i/></span><span className="catalog-info"><b>{item[0]}</b><small>{item[1]}</small></span><span className="catalog-footer">{look === item[0] ? <><Icon name="check"/> SELECTED</> : "TAP TO USE"}</span></GlassButton>)}</div><p className="carousel-hint">SWIPE SIDEWAYS TO EXPLORE ALL PRESETS</p></section>}
      {tab === "Export" && <section className="export-view"><p className="eyebrow">04 — FINAL IMAGE</p><h1>Keep the<br/><em>moment.</em></h1><div className="export-card">{currentImage ? <img src={currentImage} alt="Final image"/> : <div className="export-empty"><Icon name="photo"/><span>No photo selected yet</span></div>}</div><div className="export-details"><span>FILE TYPE</span><b>JPEG · HIGH QUALITY</b><span>SAVE LOCATION</span><b>Pictures / OTDSLR</b><span>IMAGE</span><b>{edited ? "EDITED VERSION" : "ORIGINAL VERSION"}</b></div><GlassButton className="main-action export-save" onClick={savePhoto} disabled={!hasPhoto || busy}><Icon name="save"/>{saved ? "Saved to gallery" : "Save to gallery"}</GlassButton><p className="export-note">Your source photo is never overwritten.</p></section>}
    </section>
    <nav className="bottom-nav">{["Edit","Looks","Relight","Export"].map((name,index) => <button key={name} className={"nav-item " + (tab === name ? "active" : "")} onClick={() => {pulseHaptic(); navigateTo(name);}}><span className="nav-symbol">{index === 0 ? "◫" : index === 1 ? "◈" : index === 2 ? "☼" : "↗"}</span><span>{name}</span>{tab === name && <i/>}</button>)}</nav>
    {menuOpen && <div className="modal-backdrop feature-backdrop" onClick={() => setMenuOpen(false)}>
      <section className="feature-menu" onClick={event => event.stopPropagation()}>
        <div className="modal-head"><div><p className="eyebrow">OTDSLR · PHOTO LAB</p><h2>Features</h2></div><GlassButton className="icon-button" onClick={() => setMenuOpen(false)} aria-label="Close menu"><Icon name="close"/></GlassButton></div>
        <p className="feature-intro">Everything you can do in your photo studio.</p>
        <div className="feature-list">
          <div className="feature-row"><span className="feature-icon"><Icon name="sparkle"/></span><span><b>One-tap photo processing</b><small>Apply a camera-inspired look to your photo.</small></span></div>
          <div className="feature-row"><span className="feature-icon"><Icon name="photo"/></span><span><b>Gallery app picker</b><small>Choose images from gallery apps available on your device.</small></span></div>
          <div className="feature-row"><span className="feature-icon">◈</span><span><b>9 camera looks</b><small>Auto, Natural, Portrait, Night, Landscape, Mono, CCD, Flash and Y2K.</small></span></div>
          <div className="feature-row"><span className="feature-icon">⌕</span><span><b>Photo preview controls</b><small>Pinch to zoom, double-tap to zoom and compare original with edited.</small></span></div>
          <div className="feature-row"><span className="feature-icon"><Icon name="save"/></span><span><b>Save your result</b><small>Export JPEG images to Pictures / OTDSLR. Your original stays untouched.</small></span></div>
          <div className="feature-row"><span className="feature-icon">⌁</span><span><b>Touch feedback</b><small>Native Android haptics on supported controls.</small></span></div>
        </div>
        <div className="feature-actions">
          <GlassButton className="secondary-action" onClick={() => {setMenuOpen(false);navigateTo("Looks");}}>Explore looks</GlassButton>
          <GlassButton className="main-action" onClick={() => {setMenuOpen(false);openDebug();}}>Debug log</GlassButton>
        </div>
      </section>
    </div>}
    {toast && <div className="toast-message">{toast}</div>}
    {debugOpen && <div className="modal-backdrop" onClick={() => setDebugOpen(false)}><section className="debug-modal" onClick={event => event.stopPropagation()}><div className="modal-head"><div><p className="eyebrow">SYSTEM DIAGNOSTICS</p><h2>Debug log</h2></div><GlassButton className="icon-button" onClick={() => setDebugOpen(false)}><Icon name="close"/></GlassButton></div><p className="modal-copy">App events and errors. Photo data is excluded from logs.</p><pre className="debug-content">{debugText || "No diagnostic entries yet."}</pre><div className="modal-actions"><GlassButton className="secondary-action" onClick={openDebug}>Refresh</GlassButton><GlassButton className="main-action" onClick={() => {native("copyDebugLog");notify("Debug log copied");}}>Copy log</GlassButton></div></section></div>}
  </main>;
}

export default function Root() { return <ErrorBoundary><App/></ErrorBoundary>; }
