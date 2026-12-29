import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import "./style.css";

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
  const imageRef = useRef(null);
  const touchRef = useRef(null);

  useEffect(() => {
    window.otdslr = {
      onNativeReady: () => {},
      onBusy: ({busy}) => setBusy(busy),
      onPhotoSelected: ({dataUrl}) => {
        setPhoto(dataUrl); setBefore(dataUrl); setApplied(false); setSaved(false);
        setProgress(0); setNotice("Photo ready");
      },
      onPhotoApplied: ({dataUrl, look: appliedLook}) => {
        setPhoto(dataUrl); setApplied(true); setSaved(false);
        setProgress(1); setDetail(appliedLook.replaceAll("_", " "));
        setNotice("Your photo is ready");
      },
      onProgress: ({progress, detail}) => { setProgress(progress); setDetail(detail); },
      onSaved: () => { setSaved(true); setNotice("Saved to Pictures / OTDSLR"); },
      onError: ({message}) => setNotice(message || "Something went wrong"),
      onPhotoCancelled: () => {}
    };
    window.OTDSLR?.reactReady?.();
    return () => { delete window.otdslr; };
  }, []);

  const native = (method, ...args) => {
    window.OTDSLR?.[method]?.(...args);
    window.OTDSLR?.haptic?.();
  };
  const choose = () => native("choosePhoto");
  const apply = () => { if (before && !busy && !applied) { setProgress(0.02); setNotice("Applying your look…"); native("applyPhoto", look); } };
  const save = () => { if (photo && !busy) native("savePhoto"); };
  const onTouchStart = e => { if (e.touches.length === 2) touchRef.current = {d: Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY),z:zoom}; };
  const onTouchMove = e => { if (e.touches.length === 2 && touchRef.current) { const d=Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY); setZoom(Math.max(1,Math.min(4,touchRef.current.z*d/touchRef.current.d))); } };
  const looks = ["Auto","Natural","Portrait","Night","Landscape","Monochrom","CCD","Flash","Y2K"];
  return <main className="app">
    <header className="topbar"><div className="brand">OTD<span>SLR</span></div><div className="status"><i/> ON-DEVICE</div></header>
    <section className="workspace">
      {tab === "Edit" && <div className="edit-screen">
        <div className="section-head"><div><p className="eyebrow">ONE TAP PHOTOGRAPHY</p><h1>Make it feel<br/>like a camera.</h1></div><button className="quiet" onClick={choose}>＋ Photo</button></div>
        <div className={"photo-stage "+(!photo?"empty":"")} onTouchStart={onTouchStart} onTouchMove={onTouchMove}>
          {photo ? <img ref={imageRef} src={photo} style={{transform:`scale(${zoom})`}} onClick={()=>setZoom(z=>z===1?2:1)} /> :
            <button className="empty-pick" onClick={choose}><span className="add-icon">＋</span><b>Choose a photo</b><small>JPG · PNG · HEIC</small></button>}
          {photo && <div className="photo-hint" onClick={()=>setZoom(1)}>TAP TO {zoom===1?"ZOOM":"RESET"}</div>}
        </div>
        <div className="control-area">
          <div className="control-head"><span>LOOK</span><span>{applied?"APPLIED":look.toUpperCase()}</span></div>
          <div className="look-row">{["Auto","Natural","Portrait","Night","Landscape","Monochrom"].map(x=><button key={x} className={look===x?"chip active":"chip"} onClick={()=>{setLook(x);setApplied(false);setSaved(false);}}>{x}</button>)}</div>
          <div className="action-row">
            <button className="secondary" onClick={choose}>Choose photo</button>
            <button className="primary" disabled={!before||busy||applied} onClick={apply}>{busy?"Processing…":applied?"Applied":"Apply"}</button>
          </div>
          {busy && <div className="progress-wrap"><div className="progress"><i style={{width:`${Math.max(3,progress*100)}%`}}/></div><div className="progress-copy"><span>{detail||"Preparing"}</span><span>{Math.round(progress*100)}%</span></div></div>}
        </div>
      </div>}
      {tab === "Looks" && <section className="looks-screen"><p className="eyebrow">COLOR PROFILES</p><h1>Choose your<br/>character.</h1><p className="sub">One restrained rendering at a time. Your original stays untouched.</p><div className="looks-grid">{looks.map((x,i)=><button key={x} className={look===x?"look-card selected":"look-card"} onClick={()=>{setLook(x);setTab("Edit");setApplied(false);}}><span className={"look-swatch swatch-"+i}/><b>{x}</b><small>{["Scene-aware","Balanced color","Natural skin","Highlight control","Outdoor color","Neutral B&W","CCD inspired","Direct flash","Y2K inspired"][i]}</small></button>)}</div></section>}
      {tab === "Export" && <section className="export-screen"><p className="eyebrow">YOUR FINAL IMAGE</p><h1>Ready when<br/>you are.</h1><div className="export-preview">{photo?<img src={photo}/>:<span>No photo selected</span>}</div><div className="export-meta"><span>FORMAT</span><b>JPEG · HIGH QUALITY</b><span>DESTINATION</span><b>Pictures / OTDSLR</b></div><button className="primary full" disabled={!photo||busy} onClick={save}>{saved?"Saved":"Save photo"}</button></section>}
    </section>
    <nav className="tabbar">{[["Edit","◫"],["Looks","◈"],["Export","↗"]].map(([name,icon])=><button key={name} className={tab===name?"tab active":"tab"} onClick={()=>{setTab(name);native("haptic");}}><span>{icon}</span>{name}</button>)}</nav>
    {notice && <div className="toast" onAnimationEnd={()=>setNotice("")}>{notice}</div>}
  </main>;
}
createRoot(document.getElementById("root")).render(<App/>);
