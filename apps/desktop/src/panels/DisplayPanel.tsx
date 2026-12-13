import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import type { DisplaySupport } from "../types";
import { useT } from "../i18n";

export default function DisplayPanel() {
  const [support, setSupport] = useState<DisplaySupport | null>(null);
  const [installing, setInstalling] = useState(false);
  const { t } = useT();
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null);

  const install = async () => {
    setInstalling(true);
    setResult(null);
    try {
      setResult({ ok: true, text: await invoke<string>("install_virtual_display") });
      setSupport(await invoke<DisplaySupport>("display_support"));
    } catch (err) {
      setResult({ ok: false, text: String(err) });
    } finally {
      setInstalling(false);
    }
  };

  useEffect(() => {
    const load = () =>
      invoke<DisplaySupport>("display_support")
        .then(setSupport)
        .catch((err) => console.warn("display_support failed:", err));
    load();
    const timer = window.setInterval(load, 3000);
    return () => window.clearInterval(timer);
  }, []);

  const drivers = support?.virtual_displays ?? [];
  const canExtend = (support?.monitors ?? 0) >= 2 || drivers.length > 0;

  return (
    <section className="card">
      <div className="label">
        {t.displaySupport} <span className="mono">{support ? t.screens(support.monitors) : "…"}</span>
      </div>
      <div className="modes">
        <div className="mode ok">
          <b>{t.duplicateTitle}</b>
          <span>{t.duplicateDesc}</span>
        </div>
        <div className={`mode ${canExtend ? "ok" : "off"}`}>
          <b>{t.extendTitle}</b>
          <span>
            {canExtend ? t.extendOk : t.extendOff}
          </span>
        </div>
      </div>

      {drivers.map((d) => (
        <p className="note ok" key={d.name}>
          {t.virtualDisplay}: {d.name} · {d.active ? t.virtualActive : t.virtualReady}
        </p>
      ))}

      {drivers.length === 0 && (
        <>
          <p className="note warn">
            {t.singleScreenNote}
          </p>
          <button className="btn primary" onClick={install} disabled={installing}>
            {installing ? t.installing : t.installDisplay}
          </button>
          <button className="link" onClick={() => invoke("open_driver_page")}>
            {t.driverPage}
          </button>
        </>
      )}
      {result && <p className={`note ${result.ok ? "ok" : "warn"}`}>{result.text}</p>}
    </section>
  );
}
