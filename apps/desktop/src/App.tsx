import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import Logo from "./Logo";
import { LANGUAGES, useT, type Lang, type TextKey } from "./i18n";
import type { Status } from "./types";
import ConnectionPanel from "./panels/ConnectionPanel";
import DisplayPanel from "./panels/DisplayPanel";
import CameraPanel from "./panels/CameraPanel";
import MicPanel from "./panels/MicPanel";

type Tab = "connection" | "display" | "camera" | "mic";

const TABS: { id: Tab; label: TextKey }[] = [
  { id: "connection", label: "tabConnection" },
  { id: "display", label: "tabDisplay" },
  { id: "camera", label: "tabCamera" },
  { id: "mic", label: "tabMic" },
];

export default function App() {
  const [status, setStatus] = useState<Status | null>(null);
  const [tab, setTab] = useState<Tab>("connection");
  const { t, lang, setLang } = useT();

  useEffect(() => {
    const load = () =>
      invoke<Status>("agent_status")
        .then(setStatus)
        .catch((err) => console.warn("agent_status failed:", err));
    load();
    const id = setInterval(load, 1000);
    return () => clearInterval(id);
  }, []);

  const resetPairing = async (redo: () => Promise<void>) => {
    if (!window.confirm(t.resetConfirm)) return;
    await invoke("reset_pairing");
    await redo();
  };

  const clients = status?.clients ?? [];
  const connected = clients.length > 0;

  return (
    <main className="app">
      <header className="header">
        <Logo live={connected} />
        <div className="grow">
          <h1>PORTHOLE Agent</h1>
          <p className="muted">{status ? `${status.host} · v${status.version}` : t.starting}</p>
        </div>
        <div className="header-side">
          <span className={`pill ${connected ? "pill-ok" : ""}`}>
            <span className={`dot ${connected ? "dot-live" : ""}`} />
            {connected ? t.connected : t.waiting}
          </span>
          <select
            className="lang-select"
            aria-label={t.language}
            title={t.language}
            value={lang}
            onChange={(e) => setLang(e.target.value as Lang)}
          >
            {LANGUAGES.map((l) => (
              <option key={l.id} value={l.id}>
                {l.label}
              </option>
            ))}
          </select>
        </div>
      </header>

      <nav className="segmented tabs">
        {TABS.map((item) => (
          <button key={item.id} className={tab === item.id ? "active" : ""} onClick={() => setTab(item.id)}>
            {t[item.label]}
          </button>
        ))}
      </nav>

      {tab === "connection" && <ConnectionPanel clients={clients} onReset={resetPairing} />}
      {tab === "display" && <DisplayPanel />}
      {tab === "camera" && <CameraPanel clients={clients} />}
      {tab === "mic" && <MicPanel clients={clients} />}

      <footer className="footer">
        <span className="mono muted">
          {status?.ip ?? "—"}:{status?.port ?? 7437}
        </span>
        <span className="hint">{t.trayHint}</span>
      </footer>
    </main>
  );
}
