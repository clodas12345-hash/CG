# Atualização Direta do APK Giro Certo (Sem Desinstalar)

Este projeto preserva permanentemente:
- **Package Name (`applicationId`)**: `com.rotalucro.app`
- **Banco/Histórico local**: `SharedPreferences` (`rotalucro_prefs`), cartões salvos, mapa de calor e configurações do motorista.
- **Versionamento automático**: `versionCode` e `versionName` aumentam automaticamente a cada nova compilação no GitHub (`android/version.properties` + `GITHUB_RUN_NUMBER`).

## Como configurar a Keystore Fixa (apenas 1 vez)

Para que o Android sempre ofereça **Atualizar** por cima da versão anterior sem conflito de assinatura, todas as compilações precisam usar a **mesma chave digital (keystore)**.

1. No GitHub, abra **Actions → 01 - Gerar Keystore Fixa (Executar 1 vez)** e clique em **Run workflow** (ou gere uma `.jks` própria).
2. Baixe o artefato **`RotaLucro-Keystore-Unica`** e abra `COMO_CONFIGURAR_SECRETS.txt`.
3. Em **Settings → Secrets and variables → Actions** do repositório, cadastre os 4 Secrets:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`
4. A partir daí, toda compilação de **Gerar APK Giro Certo** gera `GiroCerto-v1.1.X-cXX.apk` assinado com a mesma chave fixa.

> **Observação sobre a primeira troca:** se você instalou anteriormente o `app-debug.apk` antigo (assinado com chave temporária de debug), somente nessa primeira migração para o APK assinado de Release será necessário substituir a instalação antiga. Depois disso, **todas** as próximas versões atualizarão direto por cima preservando seus dados.
