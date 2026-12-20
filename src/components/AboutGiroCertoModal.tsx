import { X, ZoomIn } from 'lucide-react';
import { useEffect } from 'react';

interface AboutGiroCertoModalProps {
  isAboutOpen: boolean;
  isLogoZoomOpen: boolean;
  onCloseAbout: () => void;
  onOpenLogoZoom: () => void;
  onCloseLogoZoom: () => void;
}

export function AboutGiroCertoModal({
  isAboutOpen,
  isLogoZoomOpen,
  onCloseAbout,
  onOpenLogoZoom,
  onCloseLogoZoom,
}: AboutGiroCertoModalProps) {
  useEffect(() => {
    if (!isAboutOpen && !isLogoZoomOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (isLogoZoomOpen) {
          onCloseLogoZoom();
        } else if (isAboutOpen) {
          onCloseAbout();
        }
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isAboutOpen, isLogoZoomOpen, onCloseAbout, onCloseLogoZoom]);

  return (
    <>
      {isAboutOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-950/75 backdrop-blur-sm"
          onClick={onCloseAbout}
          role="dialog"
          aria-modal="true"
          aria-labelledby="about-giro-certo-title"
        >
          <div
            className="w-full max-w-lg rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 shadow-2xl overflow-hidden"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between px-5 py-4 border-b border-slate-200 dark:border-slate-800">
              <div>
                <h2
                  id="about-giro-certo-title"
                  className="text-lg font-bold text-slate-900 dark:text-white"
                >
                  Sobre o CLICK CERTO
                </h2>
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  GKD Mobility · Assistente de ganhos para motoristas
                </p>
              </div>
              <button
                type="button"
                onClick={onCloseAbout}
                className="p-2 rounded-lg text-slate-500 hover:text-slate-900 dark:text-slate-400 dark:hover:text-white hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                aria-label="Fechar janela Sobre o Click Certo"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="p-5 space-y-4 max-h-[80vh] overflow-y-auto">
              <div className="flex flex-col items-center">
                <button
                  type="button"
                  onClick={onOpenLogoZoom}
                  className="group relative w-48 h-48 p-3 rounded-2xl overflow-hidden border border-slate-200 dark:border-slate-700 bg-white shadow-lg focus:outline-none focus:ring-2 focus:ring-emerald-500"
                  title="Clique para abrir o logotipo em imagem grande"
                >
                  <img
                    src="/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png"
                    alt="Logotipo CLICK CERTO — GKD Mobility"
                    className="w-full h-full object-contain transition-transform duration-200 group-hover:scale-[1.03]"
                  />
                  <span className="absolute bottom-2 right-2 inline-flex items-center gap-1 px-2 py-1 rounded-md bg-slate-900/90 border border-slate-700 text-[10px] font-medium text-emerald-300">
                    <ZoomIn className="w-3 h-3" />
                    Ampliar
                  </span>
                </button>
                <p className="mt-2 text-xs text-slate-500 dark:text-slate-400">
                  Toque no logotipo acima para ver em tamanho grande
                </p>
              </div>

              <div className="space-y-2.5 text-sm text-slate-700 dark:text-slate-300 leading-relaxed">
                <p>
                  O <strong className="text-slate-900 dark:text-white">CLICK CERTO</strong> (GKD
                  Mobility) serve para ajudar motoristas de aplicativo da{' '}
                  <strong className="text-slate-900 dark:text-white">Uber, 99 e InDrive</strong> a
                  decidirem em segundos quais corridas realmente dão lucro.
                </p>
                <ul className="space-y-1.5 text-xs sm:text-sm text-slate-600 dark:text-slate-300 list-disc pl-5">
                  <li>
                    Calcula automaticamente o ganho por quilômetro (<strong>R$/km</strong>), por
                    hora (<strong>R$/hora</strong>) e o <strong>lucro líquido</strong> descontando
                    o custo do carro.
                  </li>
                  <li>
                    Exibe semáforo visual instantâneo (<strong>Verde</strong>,{' '}
                    <strong>Amarelo</strong> ou <strong>Vermelho</strong>) em pop-up flutuante que
                    fecha com 1 toque para liberar o clique na corrida.
                  </li>
                  <li>
                    Suporta <strong>tablet em tela dividida em 3</strong> com leitor independente e
                    clicador autônomo em apenas uma janela, com pausa automática de 10 segundos ao
                    aparecer corrida.
                  </li>
                  <li>
                    Salva cartões completos no histórico (endereços, nota, tempos e valores) e gera{' '}
                    <strong>mapa de calor por região e horário</strong> para aumentar seus ganhos.
                  </li>
                </ul>
              </div>
            </div>

            <div className="px-5 py-3 bg-slate-50 dark:bg-slate-950/60 border-t border-slate-200 dark:border-slate-800 flex justify-end">
              <button
                type="button"
                onClick={onCloseAbout}
                className="px-4 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold transition-colors"
              >
                Entendi
              </button>
            </div>
          </div>
        </div>
      )}

      {isLogoZoomOpen && (
        <div
          className="fixed inset-0 z-[60] flex flex-col items-center justify-center p-4 bg-black/90 backdrop-blur-md"
          onClick={onCloseLogoZoom}
          role="dialog"
          aria-modal="true"
          aria-label="Logotipo Click Certo em tamanho grande"
        >
          <button
            type="button"
            onClick={onCloseLogoZoom}
            className="absolute top-4 right-4 inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-slate-900/90 border border-slate-700 text-xs font-semibold text-white hover:bg-slate-800 transition-colors"
          >
            <X className="w-4 h-4" />
            Fechar
          </button>

          <div
            className="max-w-[90vw] max-h-[82vh] flex flex-col items-center"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="w-[min(88vw,540px)] aspect-square p-5 sm:p-8 rounded-3xl border border-slate-200 shadow-2xl bg-white flex items-center justify-center">
              <img
                src="/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png"
                alt="Logotipo CLICK CERTO — GKD Mobility em alta resolução"
                className="w-full h-full object-contain"
              />
            </div>
            <p className="mt-3 text-xs text-slate-300">
              CLICK CERTO · GKD Mobility (toque fora da imagem para fechar)
            </p>
          </div>
        </div>
      )}
    </>
  );
}
