import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import type { Client, Facing } from "../types";
import DevicePicker, { pick } from "./DevicePicker";
import WebcamCard from "./WebcamCard";
import { useT, type TextKey } from "../i18n";

const POLL_MS = 70;
const FACINGS: { id: Facing; label: TextKey }[] = [
  { id: "front", label: "frontCamera" },
  { id: "back", label: "backCamera" },
];

/** Polls the agent for the phone's newest camera JPEG and shows it. */
function useCameraFrames(id: number | null, active: boolean) {
  const [url, setUrl] = useState<string | null>(null);
  const [fps, setFps] = useState(0);

  useEffect(() => {
    if (id === null || !active) {
      setUrl(null);
      setFps(0);
      return;
    }
    let stopped = false;
    let after = 0;
    let current: string | null = null;
    let count = 0;
    let windowStart = performance.now();
    let timer: number | undefined;

    const tick = async () => {
      try {
        const buf = await invoke<ArrayBuffer>("camera_frame", { id, after });
        if (!stopped && buf.byteLength > 8) {
          after = Number(new DataView(buf).getBigUint64(0, true));
          const next = URL.createObjectURL(new Blob([buf.slice(8)], { type: "image/jpeg" }));
          if (current) URL.revokeObjectURL(current);
          current = next;
          setUrl(next);
          count += 1;
        }
      } catch (err) {
        console.warn("camera_frame failed:", err);
      }
      const now = performance.now();
      if (now - windowStart >= 1000) {
        setFps(Math.round((count * 1000) / (now - windowStart)));
        count = 0;
        windowStart = now;
      }
      if (!stopped) timer = window.setTimeout(tick, POLL_MS);
    };
    tick();
    return () => {
      stopped = true;
      window.clearTimeout(timer);
      if (current) URL.revokeObjectURL(current);
    };
  }, [id, active]);

  return { url, fps };
}

export default function CameraPanel({ clients }: { clients: Client[] }) {
  const [selected, setSelected] = useState<number | null>(null);
  const [wanted, setWanted] = useState<Facing>("back");
  const [mirror, setMirror] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { t } = useT();
  const client = pick(clients, selected);
  const active = client?.camera != null;
  const { url, fps } = useCameraFrames(client?.id ?? null, active);
  const lastFacing = useRef<Facing | null>(null);

  // Follow the phone when the user flips the camera there.
  useEffect(() => {
    if (client?.camera && client.camera !== lastFacing.current) {
      lastFacing.current = client.camera;
      setWanted(client.camera);
      setMirror(client.camera === "front");
    }
  }, [client?.camera]);

  const send = async (action: "start" | "stop" | "switch", facing?: Facing) => {
    if (!client) return;
    setError(null);
    try {
      await invoke("camera_control", { id: client.id, action, facing: facing ?? null });
    } catch (err) {
      setError(String(err));
    }
  };

  const chooseFacing = (f: Facing) => {
    setWanted(f);
    if (active) send("switch", f);
  };

  return (
    <>
    <section className="card">
      <div className="label">
        {t.phoneCamera} <span className="mono">{active ? `${fps} fps` : t.off}</span>
      </div>
      <DevicePicker clients={clients} selected={client?.id ?? null} onSelect={setSelected} />

      <div className="preview">
        {url ? (
          <img src={url} alt={t.phoneCamera} className={mirror ? "mirror" : ""} />
        ) : (
          <p className="muted center">
            {active ? t.waitingForPicture : t.cameraOff}
          </p>
        )}
      </div>

      <div className="segmented two">
        {FACINGS.map((f) => (
          <button
            key={f.id}
            className={wanted === f.id ? "active" : ""}
            onClick={() => chooseFacing(f.id)}
            disabled={!client}
          >
            {t[f.label]}
          </button>
        ))}
      </div>

      <div className="row">
        <button
          className={active ? "btn" : "btn primary"}
          disabled={!client}
          onClick={() => send(active ? "stop" : "start", wanted)}
        >
          {active ? t.stopCamera : t.startCamera}
        </button>
        <label className="check">
          <input type="checkbox" checked={mirror} onChange={(e) => setMirror(e.target.checked)} />
          {t.mirror}
        </label>
      </div>
      {error && <p className="note warn">{error}</p>}
      <p className="hint">
        {t.cameraHint}
      </p>
    </section>
    <WebcamCard streaming={active} />
    </>
  );
}
