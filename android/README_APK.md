# Atualização Direta do APK Giro Certo (Sem Desinstalar)

Este projeto preserva permanentemente:
- **Package Name (`applicationId`)**: `com.rotalucro.app` (nunca alterar).
- **Dados e histórico local**: `SharedPreferences` (`rotalucro_prefs`), cartões salvos com endereços, nota do passageiro, categoria, mapa de calor e metas do motorista.
- **Versionamento automático**: `versionCode` e `versionName` aumentam automaticamente a cada nova compilação no GitHub (`android/version.properties` + `GITHUB_RUN_NUMBER`).
- **Release automático no GitHub**: a cada `push` em `main`/`master` (ou execução manual com `create_release` marcado), o GitHub Actions publica `GiroCerto.apk` e a versão numerada `GiroCerto-vX.Y.Z-cNN.apk` com os hashes **SHA-256 / SHA-1** da assinatura na página **Releases** para download direto no celular.

## Opção 1 (Mais simples): 1 único secret `DEBUG_KEYSTORE_BASE64`

Mesmo padrão de assinatura fixa usado no fluxo do Controle Financeiro:

1. Gere uma keystore fixa (apenas 1 vez) com senha `android` e alias `androiddebugkey`:
   ```bash
   bash android/scripts/gerar-keystore-base64.sh
   ```
   *(Ou use uma keystore já existente criada com `androiddebugkey` / `android`.)*
2. No GitHub, abra **Settings → Secrets and variables → Actions → New repository secret**.
3. Crie o secret:
   - **`DEBUG_KEYSTORE_BASE64`** → cole todo o conteúdo de `DEBUG_KEYSTORE_BASE64.txt` (sem espaços extras).
4. Guarde o arquivo `debug.keystore` em local seguro e **nunca** troque esse secret.

## Opção 2 (Recomendada para Release): 4 secrets `ANDROID_KEYSTORE_*`

1. No GitHub, abra **Actions → 01 - Gerar Keystore Fixa (Executar 1 vez)** e clique em **Run workflow**.
2. Baixe o artefato **`RotaLucro-Keystore-Unica`** e abra `COMO_CONFIGURAR_SECRETS.txt`.
3. Em **Settings → Secrets and variables → Actions**, cadastre:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`

## Como conferir se vai atualizar por cima

Na página **Releases** do GitHub, compare o campo **SHA-256** da nova versão com a anterior:
- **SHA-256 idêntico + `versionCode` maior + `com.rotalucro.app`** → o Android atualiza por cima preservando todos os dados.
- **Somente na primeira troca** (se o app instalado veio de uma chave temporária diferente), será preciso desinstalar uma única vez antes de instalar o primeiro APK com a chave fixa.
