import React, { Component, useEffect, useRef, useState } from "react";

const LOOKS = [
  ["Auto", "Reads the scene and chooses a balanced camera profile automatically."], ["Natural", "True-to-life color, gentle contrast, and preserved skin tones."], ["Portrait", "Soft, flattering tones with natural-looking subject separation."],
  ["Night", "Tames bright lights while keeping shadows and night atmosphere."], ["Landscape", "Rich outdoor color with clear detail and balanced greens."], ["Monochrom", "Timeless black and white with controlled tonal contrast."],
  ["CCD", "A nostalgic compact-digital character with crisp color."], ["Flash", "Direct-flash-inspired contrast and bright, lively tones."], ["Y2K", "Playful early-digital color with a warm retro mood."],
  ["Leica", "Leica-inspired Film Looks with restrained color, tonal depth and expressive monochrome."]
];

const LOOK_ARTWORKS = [
  ["#152b2a", "#6f9a88", "#d7c89d", "#edf0dc"], // Auto
  ["#26372f", "#91a78c", "#d9cba9", "#f1e8d5"], // Natural
  ["#563b37", "#d58e78", "#f1c7ad", "#f6e5d2"], // Portrait
  ["#101c36", "#365c80", "#79a9b9", "#d2c8aa"], // Night
  ["#203b2d", "#76a45c", "#9dc7bd", "#e1d5a4"], // Landscape
  ["#222326", "#73777b", "#bfc2c1", "#f0eee8"], // Monochrom
  ["#173b43", "#4e8990", "#c0b58b", "#e7d9b5"], // CCD
  ["#4b3026", "#c77d43", "#f0c27d", "#fff0cf"], // Flash
  ["#382449", "#a45f9b", "#e18a83", "#74c4c1"], // Y2K
  ["#292525", "#815c53", "#c5a68a", "#e9ddc8"]  // Leica
];

function LookArtwork({ index }) {
  const palette = LOOK_ARTWORKS[index] || LOOK_ARTWORKS[0];
  const id = "look-art-" + index;
  const monochrome = index === 5;
  const night = index === 3;
  const vivid = index === 8;
  return <svg className="look-artwork" viewBox="0 0 320 190" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
    <defs>
      <linearGradient id={id + "-bg"} x1="0" y1="0" x2="1" y2="1"><stop offset="0" stopColor={palette[0]}/><stop offset=".58" stopColor={palette[1]}/><stop offset="1" stopColor={palette[2]}/></linearGradient>
      <radialGradient id={id + "-glow"}><stop offset="0" stopColor={palette[3]} stopOpacity=".92"/><stop offset="1" stopColor={palette[3]} stopOpacity="0"/></radialGradient>
      <linearGradient id={id + "-ribbon"} x1="0" y1="0" x2="1" y2="1"><stop offset="0" stopColor={palette[2]} stopOpacity=".86"/><stop offset="1" stopColor={palette[3]} stopOpacity=".18"/></linearGradient>
    </defs>
    <rect width="320" height="190" fill={"url(#" + id + "-bg)"}/>
    <circle cx={night ? 252 : 244} cy={night ? 42 : 35} r={night ? 66 : 82} fill={"url(#" + id + "-glow)"} opacity={index === 7 ? ".98" : ".7"}/>
    <path d="M0 144 C42 112 70 154 112 119 S190 87 226 122 S285 155 320 111 L320 190 L0 190Z" fill={palette[2]} opacity={monochrome ? ".55" : ".42"}/>
    <path d="M0 168 C56 130 84 171 136 145 S221 116 262 149 S300 158 320 144 L320 190 L0 190Z" fill={palette[0]} opacity=".72"/>
    <path d="M-18 116 C40 80 71 95 117 65 S202 23 252 64 S300 96 342 48" fill="none" stroke={"url(#" + id + "-ribbon)"} strokeWidth={vivid ? "19" : "13"} strokeLinecap="round" opacity=".82"/>
    <path d="M-12 130 C42 95 76 112 126 83 S212 43 264 82 S303 111 340 70" fill="none" stroke={palette[3]} strokeWidth="2" strokeLinecap="round" opacity=".55"/>
    <circle cx="76" cy="55" r={index === 2 ? 25 : 17} fill={palette[3]} opacity=".32"/>
    <circle cx="76" cy="55" r="5" fill={palette[3]} opacity=".88"/>
    <path d="M34 22 L286 22 M34 168 L286 168" stroke={palette[3]} strokeOpacity=".18" strokeWidth="1"/>
    <path d="M34 22 L34 34 M286 156 L286 168" stroke={palette[3]} strokeOpacity=".48" strokeWidth="1.4"/>
  </svg>;
}

function displayLookName(value) {
  const names = {
    NATURAL: "Natural", LEICA_NATURAL: "Natural", LEICA_PORTRAIT: "Portrait", LEICA_NIGHT: "Night",
    LEICA_LANDSCAPE: "Landscape", LEICA_MONOCHROM: "Monochrom",
    DIGICAM_CCD: "CCD", DIGICAM_FLASH: "Flash", DIGICAM_Y2K: "Y2K",
    HASSELBLAD_NATURAL_COLOR: "Hasselblad · Natural Color",
    HASSELBLAD_PORTRAIT: "Hasselblad · Portrait",
    HASSELBLAD_LANDSCAPE: "Hasselblad · Landscape", HASSELBLAD_BW: "Hasselblad · Black & White",
    NIKON_Z9_STANDARD: "Nikon Z9 · Standard", NIKON_Z9_NEUTRAL: "Nikon Z9 · Neutral",
    NIKON_Z9_VIVID: "Nikon Z9 · Vivid", NIKON_Z9_PORTRAIT: "Nikon Z9 · Portrait",
    NIKON_Z9_RICH_TONE_PORTRAIT: "Nikon Z9 · Rich Tone Portrait",
    NIKON_Z9_LANDSCAPE: "Nikon Z9 · Landscape", NIKON_Z9_FLAT: "Nikon Z9 · Flat",
    NIKON_Z9_MONOCHROME: "Nikon Z9 · Monochrome",
    LEICA_CAMERA_STANDARD: "Leica · Standard", LEICA_CAMERA_NATURAL: "Leica · Natural",
    LEICA_CAMERA_VIVID: "Leica · Vivid", LEICA_CAMERA_MONOCHROME: "Leica · Monochrome",
    LEICA_CAMERA_MONOCHROME_HC: "Leica · Monochrome High Contrast",
    "AI Auto Relight": "AI Auto Relight"
  };
  if (!value) return "Original";
  return names[value] || value.replaceAll("_", " ").replace(/\b[A-Z]+\b/g, part => part);
}

const LOOK_GUIDES = {
  Auto: { description: "Auto studies the photo before choosing a look. It considers the scene, dominant colors, brightness, contrast and whether people are present, then selects the closest matching OTDSLR profile. It is designed to make a balanced starting point rather than force a dramatic filter. Nothing changes until you press Apply Look.", source: "OTDSLR scene analysis", url: "" },
  Natural: { description: "Natural keeps the scene close to how it looked to your eyes. Colors stay believable, skin is not pushed too warm or too saturated, highlights roll off gently, and shadows keep detail instead of turning harsh. Choose it for everyday photos when you want a clean result without an obvious filter.", source: "Hasselblad Natural Colour Solution (color and tone reference)", url: "https://master.hasselblad.com/learn/hasselblad-natural-colour-solution/" },
  Portrait: { description: "Portrait gives people priority. It aims for believable skin color, softer contrast around faces and controlled sharpening so fine detail remains natural instead of looking crunchy. The background is not automatically blurred; subject separation depends on the photo and the depth information available.", source: "Sony Creative Look — PT / Portrait", url: "https://www.sony.ca/creativelook" },
  Night: { description: "Night is tuned for low-light scenes. It aims to keep lamps and other bright points from dominating, retain useful shadow detail, and preserve the mood of the dark environment. It should not turn night into daylight or flatten every shadow; noise and motion blur already present in the original photo may remain.", source: "OTDSLR custom look; not an official camera preset", url: "" },
  Landscape: { description: "Landscape gives outdoor colors a little more definition. Greens and blues become easier to distinguish, distant details gain restrained clarity, and contrast is shaped to keep both bright skies and darker foreground areas readable. It avoids pushing saturation so far that foliage or skies look artificial.", source: "Nikon Picture Controls — Landscape", url: "https://www.nikonusa.com/learn-and-explore/c/tips-and-techniques/picture-controls-step-by-step" },
  Monochrom: { description: "Monochrom removes color and builds the image from brightness alone. It separates bright areas, midtones and shadows so the subject remains readable without relying on color. The result is intended to feel tonal and photographic, not simply like a desaturated image.", source: "Nikon Picture Controls / Sony Creative Look — Monochrome", url: "https://www.nikonusa.com/learn-and-explore/c/tips-and-techniques/picture-controls-step-by-step" },
  CCD: { description: "CCD is a creative nod to early compact digital photography. It uses a more direct, crisp color character and a slightly nostalgic digital feel. It is not a literal recreation of a particular CCD sensor; real cameras differed widely in color, sharpening and highlight response.", source: "OTDSLR original creative look", url: "" },
  Flash: { description: "Flash is inspired by the look of a photograph lit with direct on-camera flash: a more clearly lit subject, firmer contrast and lively highlights. It is a creative color treatment, not a physical flash simulator. The result still depends on the original light direction, subject and background.", source: "OTDSLR original creative look", url: "" },
  Y2K: { description: "Y2K takes inspiration from early-2000s digital photos. Expect a playful color cast, a little extra punch and a nostalgic snapshot mood. It is an original OTDSLR style rather than an official camera profile, and it should not be mistaken for a faithful reproduction of a specific camera.", source: "OTDSLR original creative look", url: "" },
  Hasselblad: { description: "This OTDSLR interpretation takes inspiration from Hasselblad Natural Colour Solution (HNCS). The goal is subtle, believable color, smooth transitions between tones and careful rendering of delicate colors such as skin. It is not Hasselblad firmware or proprietary color science; it is our own camera-inspired treatment based on the broad principles described in the reference.", source: "Hasselblad Natural Colour Solution (HNCS)", url: "https://master.hasselblad.com/learn/hasselblad-natural-colour-solution/" },
  "Nikon Z9": { description: "This family follows the idea behind Nikon Picture Controls: different starting points for color, contrast and tonal response, from Neutral and Flat to Vivid, Portrait and Landscape. Each option is adapted by OTDSLR for this editor. It is not Nikon firmware and does not reproduce Nikon's proprietary processing.", source: "Nikon Picture Controls — official guide", url: "https://www.nikonusa.com/learn-and-explore/c/tips-and-techniques/picture-controls-step-by-step" },
  Leica: { description: "This family is inspired by the documented character of Leica Looks, including natural, vivid and monochrome approaches. The aim is restrained color, purposeful contrast and expressive black-and-white tonality. These are OTDSLR interpretations, not Leica camera profiles or proprietary Leica color science.", source: "Leica Looks — official guide", url: "https://leica-camera.com/en-US/photography/leica-looks" }
};

const HASSELBLAD_TYPES = [
  ["HASSELBLAD_NATURAL_COLOR", "Natural Color", "Balanced color with gentle contrast. Skin tones stay believable, bright areas transition smoothly, and the overall image remains calm rather than punchy."],
  ["HASSELBLAD_PORTRAIT", "Portrait", "A portrait-oriented rendering with natural skin color, controlled highlights and soft separation between the person and the surrounding tones."],
  ["HASSELBLAD_LANDSCAPE", "Landscape", "Outdoor color with more definition in greens and blues. Contrast adds depth while keeping skies and darker landscape areas from becoming harsh."],
  ["HASSELBLAD_BW", "Black & White", "A black-and-white treatment with smooth bright tones and deeper shadows, while preserving enough midtone detail to describe texture."]
];
const NIKON_Z9_TYPES = [
  ["NIKON_Z9_STANDARD", "Standard", "A versatile everyday profile: moderate contrast, familiar color and a balanced relationship between highlights and shadows."],
  ["NIKON_Z9_NEUTRAL", "Neutral", "Lower-key color and gentle contrast keep the image understated. This is a useful starting point when you want room for further editing."],
  ["NIKON_Z9_VIVID", "Vivid", "Stronger saturation and contrast make vivid subjects stand out. Use it when the scene can handle extra color without making skin or foliage look exaggerated."],
  ["NIKON_Z9_PORTRAIT", "Portrait", "Prioritizes believable skin color and gentle contrast around faces, while keeping the rest of the scene balanced."],
  ["NIKON_Z9_RICH_TONE_PORTRAIT", "Rich Tone Portrait", "Adds a little more depth and richness to portrait color while aiming to keep bright skin areas from looking washed out."],
  ["NIKON_Z9_LANDSCAPE", "Landscape", "Gives outdoor scenes clearer color separation, especially in greens and blues, without making every color equally intense."],
  ["NIKON_Z9_FLAT", "Flat", "Uses flatter contrast so more of the tonal range remains available for later adjustments. The preview may look less punchy by design."],
  ["NIKON_Z9_MONOCHROME", "Monochrome", "Removes color and builds a balanced monochrome image, keeping highlight, midtone and shadow detail distinct."]
];
const LEICA_TYPES = [
  ["LEICA_CAMERA_STANDARD", "Standard", "A balanced starting point with moderate contrast and realistic saturation. It aims for a composed image without a strong color cast."],
  ["LEICA_CAMERA_NATURAL", "Natural", "Keeps saturation restrained and transitions between bright and dark tones smooth, giving the image a quieter, more natural character."],
  ["LEICA_CAMERA_VIVID", "Vivid", "Makes colors and contrast more expressive. It works best when the original scene has enough light and color information to support the stronger treatment."],
  ["LEICA_CAMERA_MONOCHROME", "Monochrome", "A restrained monochrome look with gradual transitions from highlights to shadows and a quieter overall contrast."],
  ["LEICA_CAMERA_MONOCHROME_HC", "Monochrome High Contrast", "A more graphic monochrome treatment. Stronger contrast separates light from shadow, giving shapes and textures a more dramatic presence."]
];
const PROFILE_FAMILIES = { Leica: LEICA_TYPES };
const ALL_FAMILY_TYPES = [...LEICA_TYPES];

function log(level, message) {
  const safe = String(message == null ? "" : message).slice(0, 1800);
  try { window.OTDSLR && window.OTDSLR.log && window.OTDSLR.log(safe, level); } catch (_) {}
  if (level.indexOf("ERROR") >= 0) console.error("[OTDSLR]", safe);
}

function IntelligenceColorPanel({ selected, onSelect, disabled }) {
  const choices = ["Natural", "Vivid", "Vibrant", "Monochrome"];
  return <section className="intelligence-color-card" aria-label="Intelligence Color">
    <div className="intelligence-color-heading"><h2>Intelligence Color</h2><span>COLOR</span></div>
    <div className="intelligence-color-options" role="group" aria-label="Intelligence Color modes">
      {choices.map(name => <AppButton key={name} className={"intelligence-color-option intelligence-" + name.toLowerCase() + (selected === name ? " selected" : "")} aria-pressed={selected === name} disabled={disabled} onClick={() => onSelect(name)}>
        <span className="intelligence-color-dot" aria-hidden="true"/>
        <span>{name}</span>
        {selected === name && <Icon name="check"/>}
      </AppButton>)}
    </div>
  </section>;
}

function AppButton(props) {
  return <button type="button" role={props.role} aria-selected={props["aria-selected"]} aria-pressed={props["aria-pressed"]} aria-expanded={props["aria-expanded"]} className={"app-button " + (props.className || "")} onClick={event => { try { if (window.OTDSLR && typeof window.OTDSLR.haptic === "function") window.OTDSLR.haptic(); } catch (_) {} if (props.onClick) props.onClick(event); }} disabled={props.disabled} aria-label={props["aria-label"]}>
    {props.children}
  </button>;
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
  const [look, setLook] = useState(() => { try { const saved = localStorage.getItem("otdslr.selectedLook") || "Auto"; return saved.startsWith("HASSELBLAD_") || saved.startsWith("NIKON_Z9_") || saved === "AI_HASSELBLAD" || saved === "AI_NIKON_Z9" ? "Auto" : saved; } catch (_) { return "Auto"; } });
  const [inspectedLook, setInspectedLook] = useState("Auto");
  const [original, setOriginal] = useState("");
  const [editResult, setEditResult] = useState("");
  const [appliedLook, setAppliedLook] = useState("");
  const [exportInfo, setExportInfo] = useState(null);
  const [relightResult, setRelightResult] = useState("");
  const [resultMode, setResultMode] = useState("Edit");
  const [busy, setBusy] = useState(false);
  const [applyingLook, setApplyingLook] = useState(false);
  const [progress, setProgress] = useState(0);
  const [progressText, setProgressText] = useState("Preparing");
  const [showOriginal, setShowOriginal] = useState(false);
  const [saved, setSaved] = useState(false);
  const [export16Mp, setExport16Mp] = useState(false);
  const [hdEnchantment, setHdEnchantment] = useState(false);
  const [exportOptionsOpen, setExportOptionsOpen] = useState(false);
  const [exportOptionsOpen, setExportOptionsOpen] = useState(false);
  const [toast, setToast] = useState("");
  const [debugOpen, setDebugOpen] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [openFeatureCategory, setOpenFeatureCategory] = useState("Editing & Looks");
  const [openFeatureCategory, setOpenFeatureCategory] = useState("Editing & Looks");
  const [debugText, setDebugText] = useState("");
  const [bridgeReady, setBridgeReady] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [relight, setRelight] = useState(0);
  const [relightAnalyzed, setRelightAnalyzed] = useState(false);
  const [relightMask, setRelightMask] = useState("");
  const [relightMaskApplied, setRelightMaskApplied] = useState(false);
  const [relightAnalyzing, setRelightAnalyzing] = useState(false);
  const [relightMode, setRelightMode] = useState("Realistic");
  const [lightPoint, setLightPoint] = useState({ x: 50, y: 43 });
  const [softness, setSoftness] = useState(58);
  const [falloff, setFalloff] = useState(54);
  const [ambient, setAmbient] = useState(35);
  const [intelligenceColor, setIntelligenceColor] = useState("");
  const [intelligenceColorPreviewMode, setIntelligenceColorPreviewMode] = useState("");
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
  const activeResult = tab === "Relight" ? relightResult : tab === "Export" ? (resultMode === "Relight" ? relightResult : editResult) : editResult;
  const currentImage = showOriginal || !activeResult ? original : activeResult;
  const selectedFamilyType = ALL_FAMILY_TYPES.find(item => item[0] === look);
  const activeFamilyName = look.startsWith("LEICA_CAMERA_") || look === "AI_LEICA" ? "Leica" : "";
  const activeLook = selectedFamilyType
    ? [activeFamilyName + " · " + selectedFamilyType[1], selectedFamilyType[2]]
    : look.startsWith("AI_")
      ? [activeFamilyName + " · AI", "AI analyzes the photo and selects the most suitable profile from this camera family."]
      : (LOOKS.find(item => item[0] === look) || LOOKS[0]);
  const isFamilySelected = family => family === "Leica" && (look.startsWith("LEICA_CAMERA_") || look === "AI_LEICA");
  const familyTheme = family => family === "Leica" ? "family-leica" : "";

  const activeFamilyTheme = familyTheme(activeFamilyName);
  const inspectedFamilyName = inspectedLook.startsWith("AI_LEICA") || inspectedLook.startsWith("LEICA_CAMERA_") ? "Leica" : "";
  const inspectedFamilyType = ALL_FAMILY_TYPES.find(item => item[0] === inspectedLook);
  const inspectedGuide = inspectedFamilyType
    ? { description: inspectedFamilyType[2], source: inspectedFamilyName === "Nikon Z9" ? "Nikon Picture Controls — official guide; OTDSLR interpretation" : inspectedFamilyName === "Leica" ? "Leica Film Looks — official guide; OTDSLR interpretation" : "Hasselblad HNCS — official color reference; OTDSLR interpretation", url: inspectedFamilyName === "Nikon Z9" ? LOOK_GUIDES["Nikon Z9"].url : inspectedFamilyName === "Leica" ? LOOK_GUIDES.Leica.url : LOOK_GUIDES.Hasselblad.url }
    : inspectedLook.startsWith("AI_")
      ? { description: "AI will inspect the photo and choose the most suitable profile from this family. Nothing is applied until you press Apply Look.", source: LOOK_GUIDES[inspectedFamilyName].source, url: LOOK_GUIDES[inspectedFamilyName].url }
      : (LOOK_GUIDES[inspectedLook] || LOOK_GUIDES.Auto);
  const inspectedDisplayName = inspectedFamilyType ? inspectedFamilyName + " · " + inspectedFamilyType[1] : inspectedLook.startsWith("AI_") ? inspectedFamilyName + " · AI Select" : inspectedLook;
  const appliedFamilyName = appliedLook.startsWith("LEICA_CAMERA_") ? "Leica" : "";
  const inspectedIsApplied = !!appliedLook && (appliedLook === inspectedLook ||
    (inspectedLook === "AI_LEICA" && appliedFamilyName === "Leica"));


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
      cancelRelightPreview();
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
      onBusy: data => { const active = !!(data && data.busy); setBusy(active); if (active) { setProgress(value => Math.max(value, 0.02)); setProgressText(value => value === "Complete" ? "Preparing photo" : value); } },
      onPhotoSelected: data => {
        if (!data || !data.dataUrl) return;
        if (relightFrame.current !== null) cancelAnimationFrame(relightFrame.current); relightFrame.current = null; relightValue.current = 0; setOriginal(data.dataUrl); setEditResult(""); setIntelligenceColor(""); setIntelligenceColorPreviewMode(""); setAppliedLook(""); setExportInfo(null); setRelightResult(""); setResultMode("Edit"); setRelight(0); relightValue.current = 0; relightPendingValue.current = 0; relightHapticValue.current = 0; setShowOriginal(false); setSaved(false);
        setRelightAnalyzed(false); setRelightAnalyzing(false); setRelightMask(""); setRelightMaskApplied(false);
        setProgress(0); setZoom(1); notify("Photo loaded");
        log("PHOTO", "Preview received " + data.width + "x" + data.height);
      },
      onRelightPreview: data => { if (data && data.dataUrl) setRelightResult(data.dataUrl); },
      onRelightAnalyzed: data => { setRelightAnalyzing(false); setRelightAnalyzed(true); setRelightMask(data && data.maskOverlay || ""); setRelightMaskApplied(true); log("RELIGHT_ANALYSIS", "Scene profile ready; subjectMask=" + !!(data && data.hasSubjectMask)); },
      onRelightAnalysisError: data => { setRelightAnalyzing(false); notify(data && data.message || "Photo analysis failed. Previous valid mask retained."); log("RELIGHT_ANALYSIS_ERROR", data && data.message || "Unknown analysis error"); },
      onPhotoApplied: data => {
        setApplyingLook(false);
        if (data && data.dataUrl) { setEditResult(data.dataUrl); setAppliedLook(data.look || ""); setInspectedLook(data.look || "Auto"); setLook(data.look || "Auto"); setExportInfo(null); setResultMode("Edit"); }

        setShowOriginal(false); setProgress(1); setProgressText("Complete");
        setIntelligenceColor(""); setIntelligenceColorPreviewMode("");
        setSaved(false); if (!data || data.look !== "Dynamic Relight") notify("Your camera look is ready");
        log("PROCESS", "Edited preview received: " + (data && data.look || "unknown"));
      },
      onIntelligenceColorApplied: data => { if (data && data.dataUrl) { setEditResult(data.dataUrl); setIntelligenceColor(data.mode || ""); setIntelligenceColorPreviewMode(""); setShowOriginal(false); setSaved(false); setExportInfo(null); } },
      onExportInfo: data => { if (data) setExportInfo(data); },
      onRelightApplied: data => { if (data && data.dataUrl) { setRelightResult(data.dataUrl); setExportInfo(null); setResultMode("Relight"); setShowOriginal(false); setRelightAnalyzed(true); setRelightAnalyzing(false); setRelight(Number(data.strength || 0) * 100); setRelightMask(""); setRelightMaskApplied(true); setSaved(false); notify(data.changed === false ? "The lighting is already balanced" : "Relight applied"); } log("RELIGHT", "Independent relight result received"); },
      onProgress: data => { setProgress(Math.max(0, Math.min(1, Number(data && data.progress) || 0))); setProgressText(data && data.detail || "Processing"); },
      onSaved: () => { setSaved(true); notify("Saved to Pictures / OTDSLR"); log("SAVE", "Save callback received"); },
      onError: data => { setBusy(false); setApplyingLook(false); setIntelligenceColorPreviewMode(""); setRelightAnalyzing(false); notify(data && data.message || "Something went wrong"); log("NATIVE_ERROR", data && data.message || "Unknown error"); },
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

  useEffect(() => {
    if (tab === "Export" && hasPhoto) {
      setExportInfo(null);
      native("getExportInfo", resultMode === "Relight" ? "relight" : "edit");
    }
  }, [tab, hasPhoto, editResult, relightResult, resultMode]);

  function choosePhoto() { log("PHOTO", "Choose photo pressed"); native("choosePhoto"); }
  function analyzeRelight() {
    if (!hasPhoto || busy || relightAnalyzing) return;
    setRelightAnalyzing(true);
    setRelightMaskApplied(false);
    log("RELIGHT_ANALYSIS", relightAnalyzed ? "User requested a fresh subject-mask analysis" : "User requested scene and subject analysis");
    if (!native("analyzeRelight")) setRelightAnalyzing(false);
  }
  function applyLook(value = "Auto") {
    if (!hasPhoto || busy || editResult) return;
    setLook(value);
    setProgress(0.02); setProgressText("Preparing photo");
    log("PROCESS", "Apply pressed; look=" + value); setApplyingLook(true); if (!native("applyPhoto", value)) setApplyingLook(false);
  }
  function applyInspectedLook() {
    if (!hasPhoto || busy || inspectedIsApplied) return;
    const value = inspectedLook;
    selectLook(value);
    setAppliedLook("");
    setProgress(0.02); setProgressText("Preparing photo");
    log("PROCESS", "Look detail Apply pressed; look=" + value);
    setApplyingLook(true); if (!native("applyPhoto", value)) setApplyingLook(false);
  }
  function applyIntelligenceColor(mode) {
    if (!hasPhoto || !editResult || busy) return;
    setIntelligenceColor(mode);
    setIntelligenceColorPreviewMode(mode);
    setShowOriginal(false);
    setSaved(false);
    log("INTELLIGENCE_COLOR", "Apply requested; mode=" + mode);
    if (!native("applyIntelligenceColor", mode)) { setIntelligenceColor(""); setIntelligenceColorPreviewMode(""); }
  }
  function savePhoto() { if (hasPhoto && !busy) { log("SAVE", "Save pressed for " + resultMode + "; 16MP=" + export16Mp + "; HD Enchantment=" + hdEnchantment); native("savePhoto", resultMode === "Relight" ? "relight" : "edit", export16Mp, hdEnchantment); } }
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
  function resetPhoto() { cancelRelightPreview(); native("clearRelightBase"); setIntelligenceColor(""); setIntelligenceColorPreviewMode(""); setEditResult(""); setRelightResult(""); setResultMode("Edit"); setRelight(0); relightValue.current = 0; relightPendingValue.current = 0; relightHapticValue.current = 0; setShowOriginal(false); setSaved(false); setProgress(0); notify("Original photo restored"); }
  function selectLook(value) { cancelRelightPreview(); setLook(value); setRelight(0); relightValue.current = 0; relightPendingValue.current = 0; relightHapticValue.current = 0;  setEditResult(""); setShowOriginal(false); setSaved(false); setProgress(0); }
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
        <AppButton className="icon-button debug-button" onClick={() => setMenuOpen(true)} aria-label="Open features menu">···</AppButton>
      </div>
    </header>
    <section className="content" key={tab} onTouchStart={beginPageSwipe} onTouchEnd={finishPageSwipe}>
      {tab === "Edit" && <section className="edit-view">
        <div className="intro-row"><div><p className="eyebrow">ONE-TAP PHOTO STUDIO</p><h1>Give every photo<br/><em>a camera's touch.</em></h1></div><div className="version-mark">01 <span>/ 04</span></div></div>
        <div className={"preview-frame edit-preview relight-preview " + (hasPhoto ? "has-photo" : "empty-preview")} onTouchStart={touchStart} onTouchMove={touchMove}>
          {(currentImage) ? <img className="preview-image" src={currentImage} alt="Photo preview" draggable="false" style={{ transform: "scale(" + zoom + ")", filter: intelligenceColorPreviewMode === "Natural" ? "saturate(1.06) contrast(1.01)" : intelligenceColorPreviewMode === "Vivid" ? "saturate(1.34) contrast(1.06)" : intelligenceColorPreviewMode === "Vibrant" ? "saturate(1.2) contrast(1.03)" : intelligenceColorPreviewMode === "Monochrome" ? "grayscale(1) contrast(1.06)" : "none", transition: "filter 90ms linear" }} onDoubleClick={() => setZoom(value => value === 1 ? 2 : 1)}/> :
            <AppButton className="empty-picker" onClick={choosePhoto}><span className="picker-orbit"><Icon name="photo"/></span><strong>Choose a photo</strong><small>JPG · PNG · HEIC</small><span className="picker-foot">YOUR ORIGINAL STAYS UNTOUCHED</span></AppButton>}
          {hasPhoto && <div className="preview-overlay"><span className="photo-state"><i/>{editResult && !showOriginal ? "EDITED PREVIEW" : "ORIGINAL PHOTO"}</span><AppButton className="preview-action" onClick={() => setZoom(1)}>RESET</AppButton></div>}
          {hasPhoto && editResult && <div className="preview-compare" role="group" aria-label="Compare original and edited photo"><AppButton className={"compare-segment " + (showOriginal ? "active" : "")} aria-pressed={showOriginal} onClick={() => setShowOriginal(true)}>BEFORE</AppButton><AppButton className={"compare-segment " + (!showOriginal ? "active" : "")} aria-pressed={!showOriginal} onClick={() => setShowOriginal(false)}>AFTER</AppButton></div>}
          {busy && <div className="processing-shade"><div className="processing-orb"><span/></div><b>Developing your photo</b><small>{progressText}</small></div>}
        </div>
        <div className="applied-look-status">
          <div className="applied-look-copy"><p className="eyebrow">CURRENT LOOK</p><strong>{editResult ? displayLookName(appliedLook) : "No look applied"}</strong><small>{editResult ? "This is the preset currently applied to your photo." : "Auto One Tap chooses a balanced look. For manual presets, open Looks."}</small></div>
          <AppButton className="secondary-action browse-looks-button" onClick={() => navigateTo("Looks")}>Browse Looks</AppButton>
        </div>
        {editResult && appliedLook && <IntelligenceColorPanel selected={intelligenceColor} onSelect={applyIntelligenceColor} disabled={!hasPhoto || busy}/>}
        {busy && <div className="progress-block"><div className="progress-track"><i style={{width: Math.max(2, progress * 100) + "%"}}/></div><div><span>{progressText}</span><b>{Math.round(progress * 100)}%</b></div></div>}
        <div className="primary-actions"><AppButton className="secondary-action" onClick={choosePhoto} disabled={busy}><Icon name="photo"/>{hasPhoto ? "Change photo" : "Choose photo"}</AppButton><AppButton className="main-action" onClick={() => applyLook("Auto")} disabled={!hasPhoto || busy || !!editResult}><Icon name="sparkle"/>{busy ? "Processing…" : editResult ? "Look applied" : "Auto One Tap"}</AppButton></div>
        {editResult && <button className="reset-link" onClick={resetPhoto}>Start again with original photo</button>}
      </section>}
      {tab === "Relight" && <section className="relight-view">
        <p className="eyebrow">03 — INTELLIGENT LIGHTING</p>
        <div className="relight-title"><h1>Bring the<br/><em>light back.</em></h1><span>SMART FLASH</span></div>
        <p className="view-copy">Adaptive on-camera flash character, calculated from your photo. Subject-aware fill, natural falloff and protected highlights keep the ambient scene intact.</p>
        <div className={"preview-frame relight-preview " + (hasPhoto ? "has-photo" : "empty-preview")}>
          {currentImage ? <LivePreviewImage src={currentImage}/> : <AppButton className="empty-picker" onClick={choosePhoto}><span className="picker-orbit"><Icon name="photo"/></span><strong>Choose a photo</strong><small>JPG · PNG · HEIC</small><span className="picker-foot">YOUR ORIGINAL STAYS UNTOUCHED</span></AppButton>}
          {hasPhoto && <div className="preview-overlay"><span className="photo-state"><i/>{relightResult && !showOriginal ? "HARSH FLASH RESULT" : "ORIGINAL PHOTO"}</span></div>}
          {hasPhoto && relightResult && <div className="preview-compare" role="group" aria-label="Compare original and relit photo"><AppButton className={"compare-segment " + (showOriginal ? "active" : "")} aria-pressed={showOriginal} onClick={() => setShowOriginal(true)}>BEFORE</AppButton><AppButton className={"compare-segment " + (!showOriginal ? "active" : "")} aria-pressed={!showOriginal} onClick={() => setShowOriginal(false)}>AFTER</AppButton></div>}
          {relightAnalyzing && <div className="processing-shade"><div className="processing-orb"><span/></div><b>Reading the light</b><small>Balancing subject and environment…</small></div>}
        </div>
        <section className="relight-workspace-card">
          <div className="relight-card-heading"><div><p className="eyebrow">LIGHTING CHARACTER</p><h2>Choose the result you want</h2></div><span>01 / 02</span></div>
          <div className="relight-mode-picker" role="group" aria-label="Relight strength">
            {[["Soft", "Gentle lift"], ["Realistic", "Natural flash"], ["Harsh Flash", "Adaptive direct flash"]].map(([mode, description]) => <AppButton key={mode} aria-pressed={relightMode === mode} className={"relight-mode-option " + (relightMode === mode ? "selected" : "")} onClick={() => setRelightMode(mode)} disabled={busy || relightAnalyzing}><b>{mode}</b><small>{description}</small></AppButton>)}
          </div>
          <div className="relight-analysis-summary">
            <span className={"analysis-indicator " + (relightAnalyzing ? "working" : relightAnalyzed ? "complete" : "")}><i/></span>
            <div><b>{relightAnalyzing ? "Reading the light in your photo" : relightAnalyzed && relightResult ? "Relight preview is ready" : "What Auto Relight does"}</b>
              <small>{relightAnalyzing ? "Checking subject exposure, background brightness and natural light falloff." : "It adapts frontal subject fill to the scene, lifts local shadows, protects highlights and preserves ambient background detail."}</small>
            </div>
          </div>
          <AppButton className="main-action auto-relight-button" onClick={() => { if (!hasPhoto || busy || relightAnalyzing) return; setRelightAnalyzing(true); setShowOriginal(false); setSaved(false); log("RELIGHT_AUTO", "One-tap adaptive Harsh Flash requested"); if (!native("autoRelight", relightMode === "Harsh Flash" ? "harshflash" : relightMode.toLowerCase())) setRelightAnalyzing(false); }} disabled={!hasPhoto || busy || relightAnalyzing}>
            <Icon name="sparkle"/>{relightAnalyzing ? "Analyzing photo…" : relightAnalyzed && relightResult ? "Apply Relight Again" : "Auto Relight"}
          </AppButton>
          {!hasPhoto && <p className="relight-empty-hint">Choose a photo first. Your original image will remain untouched.</p>}
        </section>
        <div className="relight-footer"><span>{!hasPhoto ? "ADD A PHOTO TO START" : relightAnalyzing ? "FLASH ANALYSIS IN PROGRESS" : "NATURAL FILL · ORIGINAL DETAIL PRESERVED"}</span><AppButton className="secondary-action" disabled={!hasPhoto || busy || relightAnalyzing} onClick={resetPhoto}>Reset photo</AppButton></div>
      </section>}
      {tab === "Looks" && <section className="looks-view"><p className="eyebrow">02 — COLOR SCIENCE</p><div className="looks-heading"><h1>Find your<br/><em>signature look.</em></h1><div className="preset-counter" key="preset-counter"><strong>10</strong><span>PRESETS</span></div></div><p className="view-copy">Choose a camera family or a single look. Review its profile, then apply it without leaving this page.</p><div className="look-carousel" data-no-tab-swipe onScroll={handleLookScroll} aria-label="Camera look presets">{LOOKS.map((item, index) => { const value = PROFILE_FAMILIES[item[0]] ? "AI_LEICA" : item[0]; const selected = inspectedLook === value || (value === "AI_LEICA" && inspectedFamilyName === "Leica"); const familyApplied = value === "AI_LEICA" && appliedFamilyName === "Leica"; const isApplied = appliedLook === value || familyApplied; return <AppButton key={item[0]} className={"catalog-card " + familyTheme(item[0]) + (selected ? " chosen" : "")} aria-pressed={selected} onClick={() => { pulseHaptic(); setInspectedLook(value); }}><span className={"catalog-photo look-preview-" + index}><LookArtwork index={index}/></span><span className="catalog-info"><b>{item[0]}</b><small>{item[1]}</small></span><span className="catalog-footer">{isApplied ? <><Icon name="check"/> APPLIED</> : selected ? <><Icon name="check"/> DETAILS SHOWN</> : "VIEW DETAILS"}</span></AppButton>; })}</div><p className="carousel-hint">SWIPE SIDEWAYS TO EXPLORE ALL LOOKS</p><section className="look-detail-card" aria-live="polite"><div className="look-detail-head"><div><p className="eyebrow">LOOK DESCRIPTION</p><h2>{inspectedIsApplied && inspectedLook.startsWith("AI_") ? displayLookName(appliedLook) : inspectedDisplayName}</h2></div><span className={"look-detail-tag " + (inspectedIsApplied ? "is-applied" : "")}>{inspectedIsApplied ? "APPLIED" : "NOT APPLIED"}</span></div><AppButton className="main-action look-detail-apply" onClick={applyInspectedLook} disabled={!hasPhoto || busy || inspectedIsApplied}><Icon name="sparkle"/>{inspectedIsApplied ? "Applied to photo" : busy ? "Applying…" : "Apply Look"}</AppButton>{PROFILE_FAMILIES[inspectedFamilyName] && <div className="profile-variant-section"><div className="profile-variant-heading"><b>{inspectedFamilyName} profiles</b><small>{PROFILE_FAMILIES[inspectedFamilyName].length} variants available</small></div><div className="profile-variant-list">{PROFILE_FAMILIES[inspectedFamilyName].map(([id, name, description]) => <AppButton key={id} className={"profile-variant-row " + (inspectedLook === id ? "selected" : "") + (appliedLook === id ? " applied" : "")} onClick={() => setInspectedLook(id)}><span><b>{name}</b><small>{description}</small></span><em>{appliedLook === id ? "APPLIED" : inspectedLook === id ? "SELECTED" : "VIEW"}</em></AppButton>)}</div></div>}<p className="look-detail-copy">{inspectedGuide.description}</p><div className="look-source"><span>SOURCE</span>{inspectedGuide.url ? <a href={inspectedGuide.url} target="_blank" rel="noreferrer">{inspectedGuide.source} ↗</a> : <b>{inspectedGuide.source}</b>}</div>{!hasPhoto && <small className="look-detail-note">Choose a photo in the Edit tab first. You can explore profiles before applying one.</small>}</section></section>}
      {tab === "Export" && <section className="export-view"><p className="eyebrow">04 — FINAL IMAGE</p><h1>Keep the<br/><em>moment.</em></h1><div className="export-card">{currentImage ? <img src={currentImage} alt="Final image"/> : <div className="export-empty"><Icon name="photo"/><span>No photo selected yet</span></div>}</div><div className="export-details export-metadata"><div><span>PRESET USED</span><b>{exportInfo ? displayLookName(exportInfo.lookName) : "Reading preset…"}</b></div><div><span>FILE TYPE</span><b>{exportInfo ? exportInfo.fileType + " · Quality 100" : "JPEG"}</b></div><div><span>MEGAPIXELS</span><b>{exportInfo ? Number(exportInfo.megapixels).toFixed(1) + " MP" : "—"}</b></div><div><span>FILE SIZE</span><b>{exportInfo ? (Number(exportInfo.sizeBytes) / (1024 * 1024)).toFixed(2) + " MB" : "Calculating…"}</b></div><div><span>RESOLUTION</span><b>{exportInfo ? exportInfo.width + " × " + exportInfo.height : "—"}</b></div><div><span>SAVE LOCATION</span><b>Pictures / OTDSLR</b></div></div><div className="export-quality-wrap"><AppButton className={"export-quality-trigger " + (exportOptionsOpen ? "is-open" : "")} aria-expanded={exportOptionsOpen} onClick={() => setExportOptionsOpen(value => !value)} disabled={busy}><span><b>Export Quality</b><small>{(hdEnchantment ? "HD Enhancement" : "Standard") + " · " + (export16Mp ? "16 MP upscale" : "Native resolution")}</small></span><Icon name="chevron-down"/></AppButton>{exportOptionsOpen && <div className="export-quality-popover" role="group" aria-label="Export quality options"><div className="export-quality-option"><span><b>HD Enhancement</b><small>AI detail finishing</small></span><AppButton className={"glass-switch " + (hdEnchantment ? "is-on" : "")} role="switch" aria-checked={hdEnchantment} onClick={() => setHdEnchantment(value => !value)} disabled={busy}><i/></AppButton></div><div className="export-quality-option"><span><b>16 MP Upscale</b><small>Optional resolution upscale</small></span><AppButton className={"glass-switch " + (export16Mp ? "is-on" : "")} role="switch" aria-checked={export16Mp} onClick={() => setExport16Mp(value => !value)} disabled={busy}><i/></AppButton></div><p>Native resolution is the default.</p></div>}</div><AppButton className="main-action export-save" onClick={savePhoto} disabled={!hasPhoto || busy}><Icon name="save"/>{saved ? "Saved to gallery" : "Save to gallery"}</AppButton><p className="export-note">Your source photo is never overwritten. Native resolution is the default.</p></section>}
    </section>
    <nav className="bottom-nav"  role="tablist" aria-label="Main sections">{["Edit","Looks","Relight","Export"].map((name,index) => <button key={name} role="tab" aria-selected={tab === name} className={"nav-item " + (tab === name ? "active" : "")} onClick={() => {pulseHaptic(); navigateTo(name);}}><span className="nav-symbol">{index === 0 ? "◫" : index === 1 ? "◈" : index === 2 ? "☼" : "↗"}</span><span>{name}</span></button>)}</nav>
    {menuOpen && <div className="modal-backdrop feature-backdrop" onClick={() => setMenuOpen(false)}>
      <section className="feature-menu" onClick={event => event.stopPropagation()} aria-label="OTDSLR features menu">
        <div className="modal-head feature-menu-head"><div><p className="eyebrow">OTDSLR · PHOTO LAB</p><h2>Features</h2><p className="feature-intro">Explore the tools in your photo studio.</p></div><AppButton className="icon-button" onClick={() => setMenuOpen(false)} aria-label="Close menu"><Icon name="close"/></AppButton></div>
        <div className="feature-scroll-area">
          <div className="feature-category">
            <AppButton className={"feature-category-trigger " + (openFeatureCategory === "Editing & Looks" ? "expanded" : "")} aria-expanded={openFeatureCategory === "Editing & Looks"} onClick={() => setOpenFeatureCategory(value => value === "Editing & Looks" ? "" : "Editing & Looks")}><span><b>01</b><strong>Editing &amp; Looks</strong><small>Camera-inspired color and one-tap editing</small></span><i>{openFeatureCategory === "Editing & Looks" ? "−" : "+"}</i></AppButton>
            {openFeatureCategory === "Editing & Looks" && <div className="feature-category-items">
              <div className="feature-row"><span className="feature-icon"><Icon name="sparkle"/></span><span><b>One-tap photo processing</b><small>Apply a balanced camera-inspired look to your photo.</small></span></div>
              <div className="feature-row"><span className="feature-icon">◈</span><span><b>Camera profile matching</b><small>Explore Leica-inspired profiles and automatic profile selection.</small></span></div>
              <div className="feature-row"><span className="feature-icon">▧</span><span><b>Creative looks</b><small>Natural, Portrait, Night, Landscape, Monochrom, CCD, Flash and Y2K.</small></span></div>
              <AppButton className="feature-link" onClick={() => {setMenuOpen(false);navigateTo("Looks");}}>Explore all looks <span>↗</span></AppButton>
            </div>}
          </div>
          <div className="feature-category">
            <AppButton className={"feature-category-trigger " + (openFeatureCategory === "AI & Lighting" ? "expanded" : "")} aria-expanded={openFeatureCategory === "AI & Lighting"} onClick={() => setOpenFeatureCategory(value => value === "AI & Lighting" ? "" : "AI & Lighting")}><span><b>02</b><strong>AI &amp; Lighting</strong><small>Intelligent scene and light adjustments</small></span><i>{openFeatureCategory === "AI & Lighting" ? "−" : "+"}</i></AppButton>
            {openFeatureCategory === "AI & Lighting" && <div className="feature-category-items">
              <div className="feature-row"><span className="feature-icon"><Icon name="sparkle"/></span><span><b>AI Auto Relight</b><small>Balance subject lighting while preserving the atmosphere of the scene.</small></span></div>
              <div className="feature-row"><span className="feature-icon">◉</span><span><b>Adaptive processing</b><small>Analyze brightness, color and scene content before applying a look.</small></span></div>
            </div>}
          </div>
          <div className="feature-category">
            <AppButton className={"feature-category-trigger " + (openFeatureCategory === "Preview & Controls" ? "expanded" : "")} aria-expanded={openFeatureCategory === "Preview & Controls"} onClick={() => setOpenFeatureCategory(value => value === "Preview & Controls" ? "" : "Preview & Controls")}><span><b>03</b><strong>Preview &amp; Controls</strong><small>Review and navigate your photo</small></span><i>{openFeatureCategory === "Preview & Controls" ? "−" : "+"}</i></AppButton>
            {openFeatureCategory === "Preview & Controls" && <div className="feature-category-items">
              <div className="feature-row"><span className="feature-icon"><Icon name="photo"/></span><span><b>Gallery app picker</b><small>Choose images from gallery apps available on your device.</small></span></div>
              <div className="feature-row"><span className="feature-icon">⌕</span><span><b>Photo preview controls</b><small>Pinch or double-tap to zoom and compare Before / After.</small></span></div>
              <div className="feature-row"><span className="feature-icon">⌁</span><span><b>Touch feedback</b><small>Native Android haptics on supported controls.</small></span></div>
            </div>}
          </div>
          <div className="feature-category">
            <AppButton className={"feature-category-trigger " + (openFeatureCategory === "Export & Device" ? "expanded" : "")} aria-expanded={openFeatureCategory === "Export & Device"} onClick={() => setOpenFeatureCategory(value => value === "Export & Device" ? "" : "Export & Device")}><span><b>04</b><strong>Export &amp; Device</strong><small>Save results and inspect diagnostics</small></span><i>{openFeatureCategory === "Export & Device" ? "−" : "+"}</i></AppButton>
            {openFeatureCategory === "Export & Device" && <div className="feature-category-items">
              <div className="feature-row"><span className="feature-icon"><Icon name="save"/></span><span><b>Save your result</b><small>Export JPEG images to Pictures / OTDSLR. Your original stays untouched.</small></span></div>
              <div className="feature-row"><span className="feature-icon">⌘</span><span><b>Device connection</b><small>Use supported native Android features and haptic feedback.</small></span></div>
            </div>}
          </div>
        </div>
        <div className="feature-actions">
          <AppButton className="secondary-action" onClick={() => {setMenuOpen(false);navigateTo("Looks");}}>Explore looks</AppButton>
          <AppButton className="main-action" onClick={() => {setMenuOpen(false);openDebug();}}>Debug log</AppButton>
        </div>
      </section>
    </div>}
    {applyingLook && <div className="process-toast" role="status" aria-live="polite"><div className="process-toast-top"><span><i/> APPLYING CAMERA LOOK</span><b>{Math.round(progress * 100)}%</b></div><div className="process-toast-track"><i style={{width: Math.max(3, progress * 100) + "%"}}/></div><small>{progressText || "Preparing photo"} · You can keep exploring other tabs</small></div>}
    {toast && <div className="toast-message">{toast}</div>}
    {debugOpen && <div className="modal-backdrop" onClick={() => setDebugOpen(false)}><section className="debug-modal"  onClick={event => event.stopPropagation()}><div className="modal-head"><div><p className="eyebrow">SYSTEM DIAGNOSTICS</p><h2>Debug log</h2></div><AppButton className="icon-button" onClick={() => setDebugOpen(false)}><Icon name="close"/></AppButton></div><p className="modal-copy">App events and errors. Photo data is excluded from logs.</p><pre className="debug-content">{debugText || "No diagnostic entries yet."}</pre><div className="modal-actions"><AppButton className="secondary-action" onClick={openDebug}>Refresh</AppButton><AppButton className="main-action" onClick={() => {native("copyDebugLog");notify("Debug log copied");}}>Copy log</AppButton></div></section></div>}
  </main>;
}

export default function Root() { return <ErrorBoundary><App/></ErrorBoundary>; }
