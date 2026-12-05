#!/usr/bin/env bash
set -euo pipefail

usage() {
  cat <<'HELP'
Clarity — локальный сервер
  bash scripts/clarity.sh [--repo КАТАЛОГ] start|status|logs [СЕРВИС]|smoke|stop
  start   Собрать сервисы и дождаться готовности Ktor
  status  Показать контейнеры и проверить /health/ready
  logs    Вывести последние 100 строк журнала
  smoke   Создать тестовые демо-сессии на локальном сервере и проверить сценарий
  stop    Остановить сервисы, сохранив том PostgreSQL
HELP
}
fail() { printf 'Clarity — %s\n' "$*" >&2; exit 1; }
repo_dir=$(dirname -- "${BASH_SOURCE[0]}")/..
if [[ ${1:-} == --repo ]]; then
  [[ $# -ge 3 ]] || fail 'После --repo укажите каталог и команду.'
  repo_dir=$2
  shift 2
fi
command_name=${1:-help}
[[ $# == 0 ]] || shift
case "$command_name" in
  help|-h|--help) usage; exit 0 ;;
  logs) [[ $# -le 1 ]] || fail 'Укажите один сервис.'
        case ${1:-api} in api|postgres|mailpit|ollama) ;; *) fail 'Неизвестный сервис.' ;; esac ;;
  start|status|smoke|stop) [[ $# == 0 ]] || fail 'Лишние аргументы.' ;;
  *) usage >&2; exit 1 ;;
esac
cd -- "$repo_dir" || fail 'Каталог проекта недоступен.'
[[ -f compose.yaml && -f scripts/smoke-demo.py ]] || fail 'Не найден проект Clarity.'
api_url=${CLARITY_API_URL:-http://${CLARITY_API_BIND:-127.0.0.1}:${CLARITY_API_PORT:-18080}}
api_url=${api_url%/}
ready() {
  command -v curl >/dev/null || fail 'Требуется curl.'
  curl --silent --show-error --fail --retry "$1" --retry-all-errors --retry-delay 1 \
    --connect-timeout 2 --max-time 4 "$api_url/health/ready" || fail "API недоступен по $api_url. Проверьте порт и журнал api."
  printf '\n'
}
if [[ $command_name == smoke ]]; then
  [[ $api_url =~ ^http://(127\.0\.0\.1|localhost)(:[0-9]+)?$ ]] || fail 'Smoke создаёт тестовые данные. Укажите адрес локального учебного сервера.'
  command -v python3 >/dev/null || fail 'Требуется Python 3.'
  ready 0
  INVEST_SMOKE_URL="$api_url" python3 scripts/smoke-demo.py
  exit
fi
command -v docker >/dev/null || fail 'Требуется Docker с Compose v2.'
docker compose version >/dev/null || fail 'Команда docker compose недоступна.'
case "$command_name" in
  start) docker compose config --quiet; docker compose up --build -d; ready 30 ;;
  status) docker compose ps --all; ready 0 ;;
  logs) docker compose logs --tail 100 "$@" ;;
  stop) docker compose stop ;;
esac
