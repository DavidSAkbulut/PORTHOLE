import { useCallback, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import type { Client, Pairing, Transport } from "../types";
import { useT, type Dict } from "../i18n";

const TRANSPORTS: { id: Transport; label: string }[] = [
  { id: "wifi", label: "Wi-Fi" },
  { id: "usb", label: "USB" },
  { id: "bluetooth", label: "Bluetooth" },
];

const VIA_LABEL: Record<Transport, string> = { wifi: "Wi-Fi", usb: "USB", bluetooth: "Bluetooth" };

function roles(c: Client, t: Dict): string[] {
  const list: string[] = [];
  if (c.streaming) list.push(t.roleScreen);
  if (c.input) list.push(t.roleInput);
  if (c.camera) list.push(c.camera === "front" ? t.roleFrontCamera : t.roleBackCamera);
  if (c.mic) list.push(t.roleMic);
  return list.length ? list : [t.roleControl];
}

function since(unix: number, t: Dict): string {
  const secs = Math.max(0, Math.floor(Date.now() / 1000) - unix);
  if (secs < 60) return t.seconds(secs);
  if (secs < 3600) return t.minutes(Math.floor(secs / 60));
  return t.hoursMinutes(Math.floor(secs / 3600), Math.floor((secs % 3600) / 60));
}

interface Props {
  clients: Client[];
  onReset: (redo: () => Promise<void>) => void;
}

export default function ConnectionPanel({ clients, onReset }: Props) {
  const [transport, setTransport] = useState<Transport | null>(null);
  const [pairing, setPairing] = useState<Pairing | null>(null);
  const [busy, setBusy] = useState(false);
  const { t } = useT();

  const makeQr = useCallback(async (t: Transport) => {
    setTransport(t);
    setBusy(true);
    try {
      setPairing(await invoke<Pairing>("pairing_qr", { transport: t }));
    } catch (err) {
      setPairing({ transport: t, ok: false, message: String(err), url: null, qr_svg: null });
    } finally {
      setBusy(false);
    }
  }, []);

  return (
    <>
      <section className="card">
        <div className="label">{t.transportType}</div>
        <div className="segmented">
          {TRANSPORTS.map((item) => (
            <button
              key={item.id}
              className={transport === item.id ? "active" : ""}
              onClick={() => makeQr(item.id)}
              disabled={busy}
            >
              {item.label}
            </button>
          ))}
        </div>

        <div className="qr-area">
          {busy && <p className="muted">{t.preparing}</p>}
          {!busy && !pairing && (
            <p className="muted center">{t.chooseTransport}</p>
          )}
          {!busy && pairing?.qr_svg && (
            <div className="qr" dangerouslySetInnerHTML={{ __html: pairing.qr_svg }} />
          )}
        </div>
        {!busy && pairing && (
          <p className={`note ${pairing.ok ? "ok" : "warn"}`}>{pairing.message}</p>
        )}
        <p className="hint">
          {t.scanHintBefore}
          <b>{t.scanHintAction}</b>
          {t.scanHintAfter}
        </p>
      </section>

      <section className="card">
        <div className="label">
          {t.connectedDevices} <span className="mono">{clients.length}</span>
        </div>
        {clients.length === 0 && <p className="muted">{t.noPhonesYet}</p>}
        {clients.map((c) => (
          <div className="client" key={c.id}>
            <span className="dot dot-live" />
            <div className="grow">
              <div className="strong">{c.device}</div>
              <div className="mono muted">
                {VIA_LABEL[c.via] ?? c.via} · {c.addr}
              </div>
            </div>
            <div className="right">
              <div className="badges">
                {roles(c, t).map((r) => (
                  <span className="badge" key={r}>
                    {r}
                  </span>
                ))}
              </div>
              <div className="mono muted">{since(c.connected_at, t)}</div>
            </div>
          </div>
        ))}
        <button
          className="link"
          onClick={() => onReset(async () => (transport ? makeQr(transport) : undefined))}
        >
          {t.resetPairing}
        </button>
      </section>
    </>
  );
}
