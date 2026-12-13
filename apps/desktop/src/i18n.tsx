import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { invoke } from "@tauri-apps/api/core";

/** UI languages: English is the default, Turkish the second language. */
export type Lang = "en" | "tr";

export const LANGUAGES: { id: Lang; label: string }[] = [
  { id: "en", label: "English" },
  { id: "tr", label: "Türkçe" },
];

const en = {
  // App shell
  tabConnection: "Connection",
  tabDisplay: "Display",
  tabCamera: "Camera",
  tabMic: "Microphone",
  starting: "Starting…",
  connected: "Connected",
  waiting: "Waiting",
  resetConfirm: "Every paired phone will lose its connection. Continue?",
  trayHint: "Keeps running in the system tray when minimised.",
  language: "Language",

  // Connection
  transportType: "Connection type",
  preparing: "Preparing…",
  chooseTransport: "Choose a connection type to create the QR code.",
  scanHintBefore: "On the phone, open PORTHOLE → Home → ",
  scanHintAction: "Connect with QR",
  scanHintAfter: " and scan this code.",
  connectedDevices: "Connected devices",
  noPhonesYet: "No phone connected yet.",
  resetPairing: "Reset pairing",
  roleScreen: "SCREEN",
  roleInput: "MOUSE / KEYBOARD",
  roleFrontCamera: "FRONT CAMERA",
  roleBackCamera: "BACK CAMERA",
  roleMic: "MICROPHONE",
  roleControl: "CONTROL",
  seconds: (n: number) => `${n} s`,
  minutes: (n: number) => `${n} min`,
  hoursMinutes: (h: number, m: number) => `${h} h ${m} min`,

  // Device picker
  noPhone: "No phone connected. Scan the QR code on the Connection tab first.",

  // Display
  displaySupport: "Display support",
  screens: (n: number) => `${n} ${n === 1 ? "screen" : "screens"}`,
  duplicateTitle: "Duplicate",
  duplicateDesc: "Always works: the phone shows the PC screen.",
  extendTitle: "Extend · Second screen only",
  extendOk: "Available: the phone continues the desktop.",
  extendOff: "Needs a virtual display driver; if chosen now it works as Duplicate.",
  virtualDisplay: "Virtual display",
  virtualActive: "active",
  virtualReady: "ready (turns on when Extend is chosen)",
  singleScreenNote:
    "Windows sees a single screen on this PC. For the phone to be a real second screen, install the " +
    "Virtual Display Driver (IddCx, MIT) that comes with PORTHOLE. Setup asks for administrator " +
    "rights once; the virtual screen only turns on while a phone is connected with Extend.",
  installing: "Installing… (approve the UAC prompt)",
  installDisplay: "Install the virtual display",
  driverPage: "Driver project page",

  // Camera
  frontCamera: "Front camera",
  backCamera: "Back camera",
  phoneCamera: "Phone camera",
  off: "off",
  on: "on",
  waitingForPicture: "Waiting for the picture…",
  cameraOff: "Camera is off. Press Start.",
  stopCamera: "Stop camera",
  startCamera: "Start camera",
  mirror: "Mirror",
  cameraHint:
    "The phone asks for camera permission the first time. The camera keeps running even when " +
    "PORTHOLE goes to the background on the phone.",

  // Microphone
  phoneMic: "Phone microphone",
  soundLevel: "Sound level",
  stopMic: "Stop microphone",
  startMic: "Start microphone",
  playOutput: "Output to play on the PC",
  outputOff: "Off — don't play on the PC (level only)",
  outputDefault: "Windows default (speakers)",
  speakersWarn:
    "Playing through speakers squeals/echoes when the microphone hears them. Use headphones or set " +
    "the output to “Off” or a virtual cable.",
  cableFound: (name: string) =>
    `Virtual cable found. If you choose “${name}” as the output, the phone shows up as the ` +
    "“CABLE Output” microphone in Zoom / Teams / Discord.",
  cableHint:
    "By default the sound is not played on the PC (to avoid feedback). To use the phone as a " +
    "microphone in Zoom / Teams / Discord, install a virtual audio cable (e.g. VB-CABLE); " +
    "“CABLE Input” is chosen automatically.",

  // PC webcam
  pcWebcam: "PC webcam",
  inUse: "in use",
  ready: "ready",
  notInstalled: "not installed",
  needsWindows11: "Showing the phone as a webcam needs Windows 11. The preview still works.",
  chooseCameraBefore: "In apps (Camera, Teams, Zoom, Meet, OBS) choose ",
  chooseCameraAfter: " as the camera.",
  sendingPicture: "Sending the phone's picture.",
  appOpenedCamera: "An app opened the camera; start the camera on the phone for a picture.",
  cameraNotInstalled:
    "PORTHOLE Camera is not installed yet; once installed every app sees the phone as a webcam.",
  installCamera: "Install the virtual camera",
};

export type Dict = typeof en;

/** Keys whose value is plain text (not a formatter). */
export type TextKey = { [K in keyof Dict]: Dict[K] extends string ? K : never }[keyof Dict];

// Typed as Dict: a missing (or extra) key is a compile error.
const tr: Dict = {
  tabConnection: "Bağlantı",
  tabDisplay: "Ekran",
  tabCamera: "Kamera",
  tabMic: "Mikrofon",
  starting: "Başlatılıyor…",
  connected: "Bağlı",
  waiting: "Bekliyor",
  resetConfirm: "Eşleşmiş tüm telefonların bağlantısı geçersiz olacak. Devam edilsin mi?",
  trayHint: "Küçültünce sistem tepsisinde çalışır.",
  language: "Dil",

  transportType: "Bağlantı türü",
  preparing: "Hazırlanıyor…",
  chooseTransport: "QR kodu oluşturmak için bir bağlantı türü seçin.",
  scanHintBefore: "Telefonda PORTHOLE → Home → ",
  scanHintAction: "QR ile bağlan",
  scanHintAfter: " ile bu kodu okutun.",
  connectedDevices: "Bağlı cihazlar",
  noPhonesYet: "Henüz bağlı telefon yok.",
  resetPairing: "Eşleşmeyi sıfırla",
  roleScreen: "EKRAN",
  roleInput: "FARE / KLAVYE",
  roleFrontCamera: "ÖN KAMERA",
  roleBackCamera: "ARKA KAMERA",
  roleMic: "MİKROFON",
  roleControl: "KONTROL",
  seconds: (n) => `${n} sn`,
  minutes: (n) => `${n} dk`,
  hoursMinutes: (h, m) => `${h} sa ${m} dk`,

  noPhone: "Bağlı telefon yok. Önce Bağlantı sekmesinden QR kodu okutun.",

  displaySupport: "Ekran desteği",
  screens: (n) => `${n} ekran`,
  duplicateTitle: "Çoğalt",
  duplicateDesc: "Her zaman çalışır: telefon PC ekranını gösterir.",
  extendTitle: "Genişlet · Yalnızca ikinci ekran",
  extendOk: "Kullanılabilir: telefon masaüstünün devamı olur.",
  extendOff: "Sanal ekran sürücüsü gerekir; şu an seçilirse Çoğalt olarak çalışır.",
  virtualDisplay: "Sanal ekran",
  virtualActive: "etkin",
  virtualReady: "hazır (Genişlet seçilince açılır)",
  singleScreenNote:
    "Windows bu PC'de tek ekran görüyor. Telefonun gerçek ikinci ekran olması için PORTHOLE ile " +
    "gelen Virtual Display Driver (IddCx, MIT) kurulmalı. Kurulum bir kez yönetici izni ister; " +
    "sanal ekran yalnızca telefon Genişlet ile bağlıyken açılır.",
  installing: "Kuruluyor… (UAC penceresini onaylayın)",
  installDisplay: "Sanal ekranı kur",
  driverPage: "Sürücünün proje sayfası",

  frontCamera: "Ön kamera",
  backCamera: "Arka kamera",
  phoneCamera: "Telefon kamerası",
  off: "kapalı",
  on: "açık",
  waitingForPicture: "Görüntü bekleniyor…",
  cameraOff: "Kamera kapalı. Başlat'a basın.",
  stopCamera: "Kamerayı durdur",
  startCamera: "Kamerayı başlat",
  mirror: "Aynala",
  cameraHint:
    "İlk kullanımda telefon kamera izni ister. Telefonda PORTHOLE arka plana alınsa da " +
    "kamera çalışmaya devam eder.",

  phoneMic: "Telefon mikrofonu",
  soundLevel: "Ses seviyesi",
  stopMic: "Mikrofonu durdur",
  startMic: "Mikrofonu başlat",
  playOutput: "PC'de çalınacağı çıkış",
  outputOff: "Kapalı — PC'de çalma (yalnızca seviye)",
  outputDefault: "Windows varsayılanı (hoparlör)",
  speakersWarn:
    "Hoparlörden çalmak, mikrofon hoparlörü duyduğunda ötme/yankı yapar. Kulaklık kullanın ya " +
    "da çıkışı “Kapalı” veya sanal kabloya alın.",
  cableFound: (name) =>
    `Sanal kablo bulundu. Çıkış olarak “${name}” seçerseniz telefon, Zoom / ` +
    "Teams / Discord'da “CABLE Output” mikrofonu olarak görünür.",
  cableHint:
    "Varsayılan olarak ses PC'de çalınmaz (ötme olmasın diye). Telefonu Zoom / Teams / " +
    "Discord'da mikrofon olarak kullanmak için bir sanal ses kablosu (ör. VB-CABLE) kurun; " +
    "“CABLE Input” otomatik seçilir.",

  pcWebcam: "PC web kamerası",
  inUse: "kullanımda",
  ready: "hazır",
  notInstalled: "kurulu değil",
  needsWindows11: "Telefonu web kamerası olarak göstermek Windows 11 gerektirir. Önizleme yine de çalışır.",
  chooseCameraBefore: "Uygulamalarda (Kamera, Teams, Zoom, Meet, OBS) kamera olarak ",
  chooseCameraAfter: "'yı seçin.",
  sendingPicture: "Telefon görüntüsü gönderiliyor.",
  appOpenedCamera: "Bir uygulama kamerayı açtı; görüntü için telefonda kamerayı başlatın.",
  cameraNotInstalled:
    "PORTHOLE Camera henüz kurulu değil; kurulunca tüm uygulamalar telefonu web kamerası olarak görür.",
  installCamera: "Sanal kamerayı kur",
};

const DICTS: Record<Lang, Dict> = { en, tr };

function normalise(tag: string | null | undefined): Lang {
  return tag?.toLowerCase().startsWith("tr") ? "tr" : "en";
}

interface I18n {
  lang: Lang;
  t: Dict;
  setLang: (lang: Lang) => void;
}

const I18nContext = createContext<I18n>({ lang: "en", t: en, setLang: () => {} });

/** Holds the UI language; the agent stores it and uses it for its own texts too. */
export function I18nProvider({ children }: { children: ReactNode }) {
  // The browser's guess avoids a flash until the agent answers.
  const [lang, setLangState] = useState<Lang>(() => normalise(navigator.language));

  useEffect(() => {
    invoke<string>("get_language")
      .then((tag) => setLangState(normalise(tag)))
      .catch((err) => console.warn("get_language failed:", err));
  }, []);

  useEffect(() => {
    document.documentElement.lang = lang;
  }, [lang]);

  const setLang = useCallback((next: Lang) => {
    setLangState(next);
    invoke<string>("set_language", { lang: next })
      .then((tag) => setLangState(normalise(tag)))
      .catch((err) => console.warn("set_language failed:", err));
  }, []);

  const value = useMemo(() => ({ lang, t: DICTS[lang], setLang }), [lang, setLang]);
  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

/** The active dictionary, language and switcher. */
export function useT(): I18n {
  return useContext(I18nContext);
}
