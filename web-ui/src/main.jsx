import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import "./style.css";

function GlassButton({ children, className = "", ...props }) {
  const trackLight = event => {
    const rect = event.currentTarget.getBoundingClientRect();
    event.currentTarget.style.setProperty("--light-x", `${event.clientX - rect.left}px`);
    event.currentTarget.style.setProperty("--light-y", `${event.clientY - rect.top}px`);
  };
  return <button {...props} onPointerMove={trackLight} className={`glass-control ${className}`}>{children}</button>;
}

function App() {
  const [tab, setTab] = useState("Edit");
  const [look, setLook] = useState("Auto");
  const [photo, setPhoto] = useState("");
  const [before, setBefore] = useState("");
  const [busy, setBusy] = useState(false);
  const [progress, setProgress] = useState(0);
  const [detail, setDetail] = useState("");
  const [applied, setApplied] = useState(false);
  const [notice, setNotice] = useState("");
  const [zoom, setZoom] = useState(1);
  const [saved, setSaved] = useState(false);
  const [debugOpen, setDebugOpen] = useState(false);
  const [debugText, setDebugText] = useState("");
  const debug = (level, message) => {
    const line = String(message || "").slice(0, 1800);
    try { window.OTDSLR?.log?.(line, level); } catch (_) {}
    if (level.includes("ERROR")) console.error(`[OTDSLR:${level}]`, line);
  };
  const imageRef = useRef(null);
  const touchRef = useRef(null);

  useEffect(() => {
    debug("REACT", "React App mounted");
    requestAnimationFrame(() => {
      const root = document.getElementById("root");
      const app = root?.querySelector(".app");
      const rect = app?.getBoundingClientRect();
      debug("RENDER_DIAGNOSTIC", JSON.stringify({rootExists:!!root,rootChildren:root?.children.length||0,appExists:!!app,viewport:{width:window.innerWidth,height:window.innerHeight},appRect:rect?{x:rect.x,y:rect.y,width:rect.width,height:rect.height}:null,appDisplay:app?getComputedStyle(app).display:null,appVisibility:app?getComputedStyle(app).visibility:null,bodyHeight:document.body.getBoundingClientRect().height}));
    });
    window.onerror = (message, source, lineno, colno, error) => { debug("JS_ERROR", `${message} at ${source}:${lineno}:${colno} ${error?.stack || ""}`); };
    window.onunhandledrejection = event => debug("JS_PROMISE_ERROR", event.reason?.stack || event.reason?.message || String(event.reason));
    window.otdslr = {
      onNativeReady: () => debug("BRIDGE", "Native bridge ready"),
      onBusy: ({busy}) => setBusy(busy),
      onPhotoSelected: ({dataUrl, width, height}) => {
        debug("PHOTO", `Preview received ${width}x${height}`);
        setPhoto(dataUrl); setBefore(dataUrl); setApplied(false); setSaved(false);
        setProgress(0); setNotice("Photo ready");
      },
      onPhotoApplied: ({dataUrl, look: appliedLook}) => {
        debug("PROCESS", `Preview applied; look=${appliedLook}`);
        setPhoto(dataUrl); setApplied(true); setSaved(false);
        setProgress(1); setDetail(appliedLook.replaceAll("_", " "));
        setNotice("Your photo is ready");
      },
      onProgress: ({progress, detail}) => { setProgress(progress); setDetail(detail); },
      onSaved: () => { debug("SAVE", "Native save callback succeeded"); setSaved(true); setNotice("Saved to Pictures / OTDSLR"); },
      onError: ({message}) => { debug("NATIVE_ERROR", message || "Unknown native error"); setNotice(message || "Something went wrong"); },
      onPhotoCancelled: () => {}
    };
    window.OTDSLR?.reactReady?.();
    return () => { delete window.otdslr; window.onerror = null; window.onunhandledrejection = null; };
  }, []);

  const native = (method, ...args) => {
    window.OTDSLR?.[method]?.(...args);
    window.OTDSLR?.haptic?.();
  };
  const choose = () => { debug("PHOTO", "Choose photo tapped"); native("choosePhoto"); };
  const apply = () => { if (before && !busy && !applied) { debug("PROCESS", `Apply tapped; look=${look}`); setProgress(0.02); setNotice("Applying your look…"); native("applyPhoto", look); } };
  const save = () => { if (photo && !busy) { debug("SAVE", "Save tapped"); native("savePhoto"); } };
  const openDebug = () => { setDebugText(window.OTDSLR?.getDebugLog?.() || "Native debug bridge unavailable.\n"); setDebugOpen(true); };
  const copyDebug = () => { window.OTDSLR?.copyDebugLog?.(); setDebugText(window.OTDSLR?.getDebugLog?.() || debugText); };
  const onTouchStart = e => { if (e.touches.length === 2) touchRef.current = {d: Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY),z:zoom}; };
  const onTouchMove = e => { if (e.touches.length === 2 && touchRef.current) { const d=Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY); setZoom(Math.max(1,Math.min(4,touchRef.current.z*d/touchRef.current.d))); } };
  const looks = ["Auto","Natural","Portrait","Night","Landscape","Monochrom","CCD","Flash","Y2K"];
  return <main className="app">
    <header className="topbar">
      <div className="brand">OTD<span>SLR</span></div>
      <div className="header-actions">
        <GlassButton className="debug-trigger" onClick={openDebug}>DEBUG LOG</GlassButton>
        <div className="status"><i/> ON-DEVICE</div>
      </div>
    </header>
    <section className="workspace">
      {tab === "Edit" && <div className="edit-screen">
        <div className="section-head">
          <div><p className="eyebrow">ONE TAP PHOTOGRAPHY</p><h1>Make it feel<br/>like a camera.</h1></div>
          <GlassButton className="photo-add" onClick={choose}>＋ Photo</GlassButton>
        </div>
        <div className={"photo-stage "+(!photo?"empty":"")} onTouchStart={onTouchStart} onTouchMove={onTouchMove}>
          {photo ? <img ref={imageRef} src={photo} style={{transform:`scale(${zoom})`}} onClick={()=>setZoom(z=>z===1?2:1)} /> :
            <button className="empty-pick" onClick={choose}><span className="add-icon">＋</span><b>Choose a photo</b><small>JPG · PNG · HEIC</small></button>}
          {photo && <div className="photo-hint" onClick={()=>setZoom(1)}>TAP TO {zoom===1?"ZOOM":"RESET"}</div>}
        </div>
        <div className="control-area">
          <div className="control-head"><span>LOOK</span><span>{applied?"APPLIED":look.toUpperCase()}</span></div>
          <div className="look-row" role="group" aria-label="Photo look">
            {["Auto","Natural","Portrait","Night","Landscape","Monochrom"].map(x=><GlassButton key={x} className={look===x?"chip active":"chip"} onClick={()=>{setLook(x);setApplied(false);setSaved(false);}}>{x}</GlassButton>)}
          </div>
          <div className="action-row">
            <GlassButton className="secondary" onClick={choose}>Choose photo</GlassButton>
            <GlassButton className="primary" disabled={!before||busy||applied} onClick={apply}>{busy?"Processing…":applied?"Applied":"Apply"}</GlassButton>
          </div>
          {busy && <div className="progress-wrap"><div className="progress"><i style={{width:`${Math.max(3,progress*100)}%`}}/></div><div className="progress-copy"><span>{detail||"Preparing"}</span><span>{Math.round(progress*100)}%</span></div></div>}
        </div>
      </div>}
      {tab === "Looks" && <section className="looks-screen"><p className="eyebrow">COLOR PROFILES</p><h1>Choose your<br/>character.</h1><p className="sub">One restrained rendering at a time. Your original stays untouched.</p><div className="looks-grid">{looks.map((x,i)=><GlassButton key={x} className={look===x?"look-card selected":"look-card"} onClick={()=>{setLook(x);setTab("Edit");setApplied(false);}}><span className={"look-swatch swatch-"+i}/><b>{x}</b><small>{["Scene-aware","Balanced color","Natural skin","Highlight control","Outdoor color","Neutral B&W","CCD inspired","Direct flash","Y2K inspired"][i]}</small></GlassButton>)}</div></section>}
      {tab === "Export" && <section className="export-screen"><p className="eyebrow">YOUR FINAL IMAGE</p><h1>Ready when<br/>you are.</h1><div className="export-preview">{photo?<img src={photo}/>:<span>No photo selected</span>}</div><div className="export-meta"><span>FORMAT</span><b>JPEG · HIGH QUALITY</b><span>DESTINATION</span><b>Pictures / OTDSLR</b></div><GlassButton className="primary full" disabled={!photo||busy} onClick={save}>{saved?"Saved":"Save photo"}</GlassButton></section>}
    </section>
    <nav className="tabbar" aria-label="Main navigation">
      {["Edit","Looks","Export"].map(name=><GlassButton key={name} className={tab===name?"tab active":"tab"} onClick={()=>{setTab(name);native("haptic");}}><span className="tab-icon">{name==="Edit"?"◫":name==="Looks"?"◈":"↗"}</span>{name}</GlassButton>)}
    </nav>
    {notice && <div className="toast" onAnimationEnd={()=>setNotice("")}>{notice}</div>}
    {debugOpen && <div className="debug-backdrop"><section className="debug-sheet"><div className="debug-title"><div><p className="eyebrow">DIAGNOSTICS</p><h2>Debug log</h2></div><GlassButton className="debug-close" onClick={()=>setDebugOpen(false)}>×</GlassButton></div><p className="debug-description">Native + React errors and app events. Photo contents are excluded.</p><pre className="debug-output">{debugText || "No log entries yet."}</pre><div className="debug-actions"><GlassButton className="secondary" onClick={openDebug}>Refresh</GlassButton><GlassButton className="primary" onClick={copyDebug}>Copy log</GlassButton></div></section></div>}
  </main>;
}
const rootElement = document.getElementById("root");
try {
  if (!rootElement) throw new Error("Missing #root element");
  createRoot(rootElement).render(<App/>);
} catch (error) {
  console.error("[OTDSLR:FATAL_RENDER]", error);
  if (rootElement) rootElement.textContent = "OTDSLR could not render. Open DEBUG LOG for diagnostics.";
  try { window.OTDSLR?.log?.(String(error?.stack || error), "FATAL_RENDER_ERROR"); } catch (_) {}
}
