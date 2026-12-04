#!/usr/bin/env bash
#
# Teste de fumaça de RENDERIZAÇÃO das páginas públicas em produção.
#
# Por que existe: as páginas /p/{token} e /admin/{token} chegaram a responder
# HTTP 200 com o HTML cortado no meio — o Tomcat abortava a resposta no ponto em
# que a sessão era criada depois de o buffer de 8 KB já ter sido commitado.
# Healthcheck não vê (o container estava healthy), monitor de status code não vê
# (o status era 200) e o Caddy só registrava um "warn" no log.
#
# Regra que este script cobra: cada URL é buscada SEM cookie nenhum, como
# visitante de primeira viagem. Com cookie de sessão o defeito ficava invisível —
# era exatamente por isso que funcionava no navegador de quem já tinha aberto o
# site antes e falhava para quem chegava pelo link do WhatsApp.
#
# Uso (na VPS, na raiz do projeto):
#   bash scripts/smoke-render.sh                    # lê .smoke-urls
#   bash scripts/smoke-render.sh <url> [<url>…]      # URL(s) avulsa(s)
#   bash scripts/smoke-render.sh --alert             # avisa no Telegram ao falhar
#   bash scripts/smoke-render.sh --quiet --alert     # só fala quando há problema
#
# Formato de .smoke-urls (uma por linha, '#' comenta):
#   https://…/p/p_xxx|Salvar lista
#   https://…/admin/adm_xxx|Painel do organizador
# O trecho depois do '|' é opcional: marcador que precisa existir no corpo.
#
# Códigos de saída: 0 = tudo renderizou; 1 = alguma página falhou; 2 = uso/config.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
project_dir="$(cd -- "$script_dir/.." && pwd)"
cd "$project_dir"

alert=0
quiet=0
urls=()
for arg in "$@"; do
    case "$arg" in
        --alert) alert=1 ;;
        --quiet) quiet=1 ;;
        -*) echo "ERRO: opção desconhecida '$arg'." >&2; exit 2 ;;
        *) urls+=("$arg") ;;
    esac
done

for cmd in curl grep mktemp date; do
    command -v "$cmd" >/dev/null 2>&1 || { echo "ERRO: comando '$cmd' não encontrado." >&2; exit 2; }
done

# Aviso opcional no Telegram. Token: variável de ambiente ou ~/.hermes/.env.
# Destino: ALERT_TELEGRAM_CHAT ou a linha equivalente em .smoke.env (fora do git).
notify() {
    local text="$1" token chat
    chat="${ALERT_TELEGRAM_CHAT:-}"
    if [[ -z "$chat" && -f "$project_dir/.smoke.env" ]]; then
        chat="$(grep -E '^ALERT_TELEGRAM_CHAT=' "$project_dir/.smoke.env" | tail -1 | cut -d= -f2- | tr -d '"' || true)"
    fi
    token="${TELEGRAM_BOT_TOKEN:-}"
    if [[ -z "$token" && -f "$HOME/.hermes/.env" ]]; then
        token="$(grep -E '^TELEGRAM_BOT_TOKEN=' "$HOME/.hermes/.env" | tail -1 | cut -d= -f2- | tr -d '"' || true)"
    fi
    if [[ -z "$token" || -z "$chat" ]]; then
        echo "(alerta não enviado: TELEGRAM_BOT_TOKEN ou ALERT_TELEGRAM_CHAT ausente)" >&2
        return 1
    fi
    curl -sS --max-time 15 -o /dev/null -X POST "https://api.telegram.org/bot$token/sendMessage" \
        -d "chat_id=$chat" --data-urlencode "text=$text" >/dev/null || return 1
}

if [[ ${#urls[@]} -eq 0 ]]; then
    urls_file="${SMOKE_URLS_FILE:-$project_dir/.smoke-urls}"
    if [[ ! -f "$urls_file" ]]; then
        echo "ERRO: nenhuma URL informada e '$urls_file' não existe." >&2
        echo "      Crie o arquivo com uma URL por linha (veja o cabeçalho do script)." >&2
        exit 2
    fi
    while IFS= read -r line; do
        line="${line%%#*}"
        # só as pontas: espaço dentro do marcador ("Salvar lista") é significativo
        line="$(printf '%s' "$line" | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')"
        [[ -n "$line" ]] && urls+=("$line")
    done < "$urls_file"
fi

[[ ${#urls[@]} -gt 0 ]] || { echo "ERRO: lista de URLs vazia." >&2; exit 2; }

min_bytes="${SMOKE_MIN_BYTES:-8000}"
timeout_s="${SMOKE_TIMEOUT:-25}"
state_file="${SMOKE_STATE_FILE:-$HOME/.local/state/amigo-smoke.state}"
mkdir -p "$(dirname "$state_file")" 2>/dev/null || true

work_dir="$(mktemp -d)"
trap 'rm -rf "$work_dir"' EXIT

failures=()
report=()

for entry in "${urls[@]}"; do
    url="${entry%%|*}"
    marker=""
    [[ "$entry" == *"|"* ]] && marker="${entry#*|}"

    jar="$work_dir/jar.$RANDOM"   # jar vazio: nenhum cookie é reaproveitado
    body="$work_dir/body.$RANDOM"
    code="$(curl -sS -o "$body" -w '%{http_code}' --max-time "$timeout_s" \
        --cookie-jar "$jar" --cookie "$jar" "$url" 2>"$work_dir/err" || true)"
    bytes="$( [[ -f "$body" ]] && wc -c < "$body" || echo 0 )"
    reason=""

    if [[ "$code" != "200" ]]; then
        reason="HTTP $code"
    elif ! grep -q '</html>' "$body"; then
        reason="HTML truncado (sem </html>)"
    elif [[ "$bytes" -lt "$min_bytes" ]]; then
        reason="corpo curto (${bytes}B < ${min_bytes}B)"
    elif [[ -n "$marker" ]] && ! grep -qF "$marker" "$body"; then
        reason="faltou o marcador '$marker'"
    fi

    if [[ -z "$reason" ]]; then
        report+=("OK   ${url}  ${bytes}B")
    else
        report+=("FALHA ${url}  ${bytes}B  ${reason}")
        failures+=("${url} — ${reason} (${bytes}B)")
    fi
done

if [[ "$quiet" == "0" || ${#failures[@]} -gt 0 ]]; then
    printf '%s\n' "${report[@]}"
fi

now="$(date -u +%s)"
last_state="$(cat "$state_file" 2>/dev/null || echo '')"
last_status="${last_state%% *}"
last_ts="${last_state##* }"
[[ "$last_ts" =~ ^[0-9]+$ ]] || last_ts=0

if [[ ${#failures[@]} -eq 0 ]]; then
    if [[ "$last_status" == "fail" && "$alert" == "1" ]]; then
        notify "Amigo Secreto: renderização normalizada — ${#urls[@]} página(s) verificada(s)." || true
    fi
    printf 'ok %s\n' "$now" > "$state_file"
    exit 0
fi

printf 'fail %s\n' "$now" > "$state_file"
if [[ "$alert" == "1" ]]; then
    # Não repetir o mesmo aviso a cada execução: reavisa a cada 6 h enquanto falhar.
    if [[ "$last_status" != "fail" ]] || (( now - last_ts > 21600 )); then
        msg="Amigo Secreto — página com problema:"
        for f in "${failures[@]}"; do msg="$msg"$'\n'"• $f"; done
        notify "$msg" || true
    fi
fi
exit 1
