import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import type { WebcamStatus } from "../types";
import { useT } from "../i18n";

const REFRESH_MS = 3000;

/** PORTHOLE Camera: the phone camera as a webcam for Teams, Zoom, OBS and the browser. */
export default function WebcamCard({ streaming }: { streaming: boolean }) {
  const [status, setStatus] = useState<WebcamStatus | null>(null);
  const [installing, setInstalling] = useState(false);
  const { t } = useT();
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null);

  useEffect(() => {
    let stopped = false;
    const refresh = () =>
      invoke<WebcamStatus>("webcam_status")
        .then((s) => !stopped && setStatus(s))
        .catch((err) => console.warn("webcam_status failed:", err));
    refresh();
    const timer = window.setInterval(refresh, REFRESH_MS);
    return () => {
      stopped = true;
      window.clearInterval(timer);
    };
  }, []);

  const install = async () => {
    setInstalling(true);
    setResult(null);
    try {
      setResult({ ok: true, text: await invoke<string>("install_webcam") });
      setStatus(await invoke<WebcamStatus>("webcam_status"));
    } catch (err) {
      setResult({ ok: false, text: String(err) });
    } finally {
      setInstalling(false);
    }
  };

  return (
    <section className="card">
      <div className="label">
        {t.pcWebcam}{" "}
        <span className="mono">
          {!status ? "…" : status.in_use ? t.inUse : status.installed ? t.ready : t.notInstalled}
        </span>
      </div>
      {status && !status.supported && (
        <p className="note warn">{t.needsWindows11}</p>
      )}
      {status?.supported && status.installed && (
        <p className="note ok">
          {t.chooseCameraBefore}
          <strong>PORTHOLE Camera</strong>
          {t.chooseCameraAfter}{" "}
          {status.in_use ? (streaming ? t.sendingPicture : t.appOpenedCamera) : ""}
        </p>
      )}
      {status?.supported && !status.installed && (
        <>
          <p className="note warn">{t.cameraNotInstalled}</p>
          <div className="row">
            <button className="btn primary" onClick={install} disabled={installing}>
              {installing ? t.installing : t.installCamera}
            </button>
          </div>
        </>
      )}
      {result && <p className={`note ${result.ok ? "ok" : "warn"}`}>{result.text}</p>}
    </section>
  );
}
