#!/usr/bin/env bash
# ============================================================
# RAG 问答延迟基准：同一问题连问 N 次，量化「冷启动全链路 → 语义缓存命中」的延迟差。
# 输出每次端到端耗时，以及 rag_retrieval_log 中的 mode / ttft_ms / cache_hit。
#
# 用法:
#   scripts/bench-rag.sh <conversationId> "<问题>" [次数=3] [后端URL=http://localhost:8080]
# 示例:
#   scripts/bench-rag.sh 2 "隐马尔可夫模型如何用于交通拥堵时间预测？" 3
#
# 环境变量:
#   DB_URL / DB_USERNAME / DB_PASSWORD  连接 MySQL（默认 localhost:3306/ragadb root/123456）
#   MYSQL_CMD                           mysql 客户端路径（默认取 PATH 中的 mysql）
# ============================================================
set -euo pipefail

CONV_ID="${1:?用法: bench-rag.sh <conversationId> \"<问题>\" [次数]}"
QUESTION="${2:?缺少问题文本}"
COUNT="${3:-3}"
BASE_URL="${4:-http://localhost:8080}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_NAME="${DB_NAME:-ragadb}"
DB_USER="${DB_USERNAME:-root}"
DB_PWD="${DB_PASSWORD:-123456}"
MYSQL="${MYSQL_CMD:-mysql}"

LOGIN=$(curl -s -X POST "$BASE_URL/api/auth/login" -H "Content-Type: application/json" \
  -d "{\"username\":\"$DB_USER\",\"password\":\"$DB_PWD\"}")
TOKEN=$(echo "$LOGIN" | sed 's/.*"accessToken":"\([^"]*\)".*/\1/')
[ -n "$TOKEN" ] || { echo "登录失败: $LOGIN" >&2; exit 1; }

echo "conversationId=$CONV_ID 问题=$QUESTION 次数=$COUNT"
echo "------------------------------------------"

for i in $(seq 1 "$COUNT"); do
  # Windows Git Bash 下 curl 内联中文会按 GBK 编码，必须写 UTF-8 文件再 --data @file
  printf '{"conversationId":%s,"content":"%s"}' "$CONV_ID" "$QUESTION" > /tmp/bench-chat.json
  START=$(date +%s%3N)
  curl -sN -X POST "$BASE_URL/api/chat/stream" \
    -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
    --data @/tmp/bench-chat.json > /dev/null 2>&1
  END=$(date +%s%3N)
  MS=$((END-START))
  ROW=$("$MYSQL" -h"$DB_HOST" -u"$DB_USER" -p"$DB_PWD" --default-character-set=utf8mb4 "$DB_NAME" \
    -N -e "SELECT CONCAT(mode,' | ttft=',ttft_ms,'ms | cache_hit=',cache_hit) FROM rag_retrieval_log ORDER BY id DESC LIMIT 1" 2>/dev/null)
  printf "第%d次: 端到端 %dms | %s\n" "$i" "$MS" "$ROW"
done

echo "------------------------------------------"
echo "提示: 首次为冷启动（全链路），后续为语义缓存命中（端到端延迟可降低 99%）"
