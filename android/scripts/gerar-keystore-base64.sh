#!/usr/bin/env bash
set -euo pipefail

# Gera uma keystore fixa compatível com o secret DEBUG_KEYSTORE_BASE64 do GitHub Actions.
# Execute este script apenas UMA vez em uma máquina com Java/keytool instalado.
# Nunca faça commit do arquivo debug.keystore ou DEBUG_KEYSTORE_BASE64.txt no Git.

OUT_DIR="${1:-./keystore_local}"
mkdir -p "$OUT_DIR"

KEYSTORE_PATH="$OUT_DIR/debug.keystore"
BASE64_PATH="$OUT_DIR/DEBUG_KEYSTORE_BASE64.txt"

if [ -f "$KEYSTORE_PATH" ]; then
  echo "Aviso: $KEYSTORE_PATH já existe. Remova ou escolha outra pasta para não sobrescrever sua chave atual."
  exit 1
fi

keytool -genkey -v \
  -keystore "$KEYSTORE_PATH" \
  -storepass android \
  -alias androiddebugkey \
  -keypass android \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -dname "CN=Android Debug,O=Android,C=US"

if base64 -w 0 "$KEYSTORE_PATH" > "$BASE64_PATH" 2>/dev/null; then
  true
else
  # macOS / BSD fallback
  base64 -i "$KEYSTORE_PATH" | tr -d '\r\n' > "$BASE64_PATH"
fi

echo ""
echo "Keystore fixa gerada com sucesso:"
echo "  Arquivo: $KEYSTORE_PATH"
echo "  Base64:  $BASE64_PATH"
echo ""
echo "Próximos passos no GitHub:"
echo "  1. Settings -> Secrets and variables -> Actions -> New repository secret"
echo "  2. Nome:  DEBUG_KEYSTORE_BASE64"
echo "  3. Valor: cole TODO o conteúdo de $BASE64_PATH"
echo "  4. Guarde $KEYSTORE_PATH em local seguro (nunca troque essa chave!)."
