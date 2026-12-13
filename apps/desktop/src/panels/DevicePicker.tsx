import type { Client } from "../types";
import { useT } from "../i18n";

interface Props {
  clients: Client[];
  selected: number | null;
  onSelect: (id: number) => void;
}

/** Chooses which connected phone a camera / microphone panel controls. */
export default function DevicePicker({ clients, selected, onSelect }: Props) {
  const { t } = useT();
  if (clients.length === 0) {
    return <p className="muted">{t.noPhone}</p>;
  }
  if (clients.length === 1) {
    return <div className="strong">{clients[0].device}</div>;
  }
  return (
    <select
      className="select"
      value={selected ?? ""}
      onChange={(e) => onSelect(Number(e.target.value))}
    >
      {clients.map((c) => (
        <option key={c.id} value={c.id}>
          {c.device} · {c.addr}
        </option>
      ))}
    </select>
  );
}

/** The selected phone, falling back to the first one connected. */
export function pick(clients: Client[], selected: number | null): Client | null {
  return clients.find((c) => c.id === selected) ?? clients[0] ?? null;
}
