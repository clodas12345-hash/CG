import {
  Bell,
  BookOpen,
  Camera,
  Info,
  MapPin,
  Mic,
  ShieldCheck,
  Users,
  X,
} from 'lucide-react';
import { useEffect, useState } from 'react';

interface DeviceSettingsModalProps {
  isOpen: boolean;
  onClose: () => void;
  onOpenAbout: () => void;
  onOpenLogoZoom: () => void;
}

export function DeviceSettingsModal({
  isOpen,
  onClose,
  onOpenAbout,
  onOpenLogoZoom,
}: DeviceSettingsModalProps) {
  const [notifStatus, setNotifStatus] = useState<string>(() =>
    typeof Notification !== 'undefined' ? Notification.permission : 'unsupported'
  );
  const [mediaStatus, setMediaStatus] = useState<'idle' | 'granted' | 'denied'>('idle');
  const [geoStatus, setGeoStatus] = useState<'idle' | 'granted' | 'denied'>('idle');
  const [contactsNote, setContactsNote] = useState<string | null>(null);

  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  const requestNotifications = async () => {
    if (typeof Notification === 'undefined') {
      setNotifStatus('unsupported');
      return;
    }
    const res = await Notification.requestPermission();
    setNotifStatus(res);
    if (res === 'granted') {
      new Notification('CLICK CERTO · Notificações Ativas', {
        body: 'Alertas flutuantes e push liberados para novas corridas.',
        icon: '/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png',
        badge: '/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png',
      });
    }
  };

  const requestCameraAndMic = async () => {
    if (!navigator.mediaDevices?.getUserMedia) {
      setMediaStatus('denied');
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: true, audio: true });
      stream.getTracks().forEach((t) => t.stop());
      setMediaStatus('granted');
    } catch {
      setMediaStatus('denied');
    }
  };

  const requestGeolocation = () => {
    if (!navigator.geolocation) {
      setGeoStatus('denied');
      return;
    }
    navigator.geolocation.getCurrentPosition(
      () => setGeoStatus('granted'),
      () => setGeoStatus('denied'),
      { enableHighAccuracy: true, timeout: 8000 }
    );
  };

  const requestContacts = async () => {
    const nav = navigator as Navigator & {
      contacts?: { select: (props: string[], opts?: { multiple?: boolean }) => Promise<unknown[]> };
    };
    if (nav.contacts?.select) {
      try {
        await nav.contacts.select(['name', 'tel'], { multiple: false });
        setContactsNote('Permissão de contatos verificada no navegador.');
        return;
      } catch {
        setContactsNote('Seleção de contatos cancelada ou bloqueada.');
        return;
      }
    }
    setContactsNote('No Android APK, a permissão READ_CONTACTS já é solicitada diretamente pelo sistema.');
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-950/75 backdrop-blur-sm"
      onClick={onClose}
      role="dialog"
      aria-modal="true"
      aria-labelledby="device-settings-title"
    >
      <div
        className="w-full max-w-2xl rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 shadow-2xl overflow-hidden flex flex-col max-h-[88vh]"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between px-5 py-4 border-b border-slate-200 dark:border-slate-800 shrink-0">
          <div>
            <h2
              id="device-settings-title"
              className="text-lg font-bold text-slate-900 dark:text-white"
            >
              Configurações do Aparelho
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400">
              Notificações, permissões, manual de instruções e informações do Click Certo
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="p-2 rounded-lg text-slate-500 hover:text-slate-900 dark:text-slate-400 dark:hover:text-white hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
            aria-label="Fechar configurações do aparelho"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="p-5 space-y-6 overflow-y-auto">
          {/* Notifications & Permissions */}
          <section className="space-y-3">
            <div className="flex items-center gap-2">
              <ShieldCheck className="w-4 h-4 text-emerald-500" />
              <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
                Notificações e Permissões do Sistema
              </h3>
            </div>
            <p className="text-xs text-slate-500 dark:text-slate-400">
              Libere push, alertas flutuantes, câmera, microfone, localização e contatos. No APK Android, sobreposição de tela, acessibilidade e execução em segundo plano também ficam aqui.
            </p>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              <button
                type="button"
                onClick={requestNotifications}
                className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
              >
                <span className="inline-flex items-center gap-2">
                  <Bell className="w-4 h-4 text-emerald-500" />
                  Notificações Push e Flutuantes
                </span>
                <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
                  {notifStatus === 'granted' ? 'Liberado' : notifStatus === 'denied' ? 'Bloqueado' : 'Ativar'}
                </span>
              </button>

              <button
                type="button"
                onClick={requestCameraAndMic}
                className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
              >
                <span className="inline-flex items-center gap-2">
                  <Camera className="w-4 h-4 text-sky-500" />
                  <Mic className="w-4 h-4 text-sky-500 -ml-1" />
                  Câmera e Microfone
                </span>
                <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
                  {mediaStatus === 'granted' ? 'Liberado' : mediaStatus === 'denied' ? 'Negado' : 'Ativar'}
                </span>
              </button>

              <button
                type="button"
                onClick={requestGeolocation}
                className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
              >
                <span className="inline-flex items-center gap-2">
                  <MapPin className="w-4 h-4 text-amber-500" />
                  Localização (Mapa de Calor)
                </span>
                <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
                  {geoStatus === 'granted' ? 'Liberado' : geoStatus === 'denied' ? 'Negado' : 'Ativar'}
                </span>
              </button>

              <button
                type="button"
                onClick={requestContacts}
                className="flex items-center justify-between gap-2 px-3.5 py-2.5 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 transition-colors"
              >
                <span className="inline-flex items-center gap-2">
                  <Users className="w-4 h-4 text-emerald-500" />
                  Contatos
                </span>
                <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
                  {contactsNote ? 'Verificado' : 'Ativar'}
                </span>
              </button>
            </div>

            {contactsNote && (
              <p className="text-[11px] text-slate-500 dark:text-slate-400">
                {contactsNote}
              </p>
            )}
          </section>

          {/* Instruction Manual */}
          <section className="space-y-2.5">
            <div className="flex items-center gap-2">
              <BookOpen className="w-4 h-4 text-sky-500" />
              <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
                Manual de Instruções
              </h3>
            </div>
            <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/70 p-4 space-y-2.5 text-xs text-slate-700 dark:text-slate-300 leading-relaxed">
              <p>
                <strong>1. Metas e semáforo:</strong> defina seus valores mínimos de R$/km, R$/hora e o custo do veículo por km. O Click Certo classifica corridas em <strong>Verde (Ótima)</strong>, <strong>Amarela (Avaliar)</strong> ou <strong>Vermelha (Ruim)</strong>.
              </p>
              <p>
                <strong>2. Celular e Tablet (1, 2 ou 3 telas):</strong> o Click Certo se ajusta automaticamente à tela única do celular, tela única do tablet, tela dividida em 2 (lado a lado ou superior/inferior) e tela dividida em 3 partes. Cada janela aberta é lida de forma independente, enquanto o clicador automático atua em apenas 1 janela escolhida.
              </p>
              <p>
                <strong>3. Pop-up e pausa de 10 segundos:</strong> quando aparece uma corrida, o clicador pausa automaticamente por 10s. Ao tocar no pop-up flutuante, ele fecha na hora para liberar o clique direto na corrida.
              </p>
              <p>
                <strong>4. Acessibilidade no Android 13+ (Configurações restritas):</strong> se o Android bloquear a ativação de Acessibilidade para APK instalado fora da loja, abra <em>Configurações → Aplicativos → Click Certo → menu ⋮ (canto superior direito) → Permitir configurações restritas</em> e ative novamente.
              </p>
              <p>
                <strong>5. Histórico e Mapa de Calor:</strong> todas as corridas exibidas e aceitas são salvas localmente com endereço, nota do passageiro, tempos de busca e viagem, alimentando o mapa de calor por região e horário.
              </p>
            </div>
          </section>

          {/* Brand & About Card inside Settings Gear */}
          <section className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/70 p-3.5 flex items-center justify-between gap-3">
            <div className="flex items-center gap-3 min-w-0">
              <button
                type="button"
                onClick={onOpenLogoZoom}
                className="w-12 h-12 p-1 rounded-xl overflow-hidden border border-slate-200 dark:border-slate-700 bg-white shrink-0 hover:scale-105 transition-transform"
                title="Ampliar logotipo Click Certo"
              >
                <img
                  src="/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png"
                  alt="CLICK CERTO · GKD Mobility"
                  className="w-full h-full object-contain"
                />
              </button>
              <div className="min-w-0">
                <button
                  type="button"
                  onClick={() => {
                    onClose();
                    onOpenAbout();
                  }}
                  className="text-sm font-bold text-slate-900 dark:text-white hover:text-emerald-500 dark:hover:text-emerald-400 transition-colors text-left"
                >
                  CLICK CERTO · GKD Mobility
                </button>
                <p className="text-[11px] text-slate-500 dark:text-slate-400 truncate">
                  Toque no logotipo para ampliar ou veja sobre o aplicativo
                </p>
              </div>
            </div>

            <button
              type="button"
              onClick={() => {
                onClose();
                onOpenAbout();
              }}
              className="inline-flex items-center gap-1.5 px-3 py-2 rounded-xl border border-slate-200 dark:border-slate-700 hover:bg-slate-100 dark:hover:bg-slate-800 text-xs font-semibold text-slate-700 dark:text-slate-200 shrink-0 transition-colors"
            >
              <Info className="w-3.5 h-3.5 text-emerald-500" />
              Sobre
            </button>
          </section>
        </div>
      </div>
    </div>
  );
}
