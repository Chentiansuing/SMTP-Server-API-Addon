#!/usr/bin/env bash
# 1.1 Beta 1: standalone self-test for the pure-Java core (no Minecraft/Fabric needed).
set -e
cd "$(dirname "$0")/.."
OUT=/tmp/ssaa-selftest-b1
rm -rf "$OUT"
mkdir -p "$OUT"
javac -encoding UTF-8 -d "$OUT" \
  src/main/java/com/owner/smtpapi/SmtpApi.java \
  src/main/java/com/owner/smtpapi/SmtpConfig.java \
  src/main/java/com/owner/smtpapi/SmtpSender.java \
  src/main/java/com/owner/smtpapi/SmtpPresets.java \
  src/main/java/com/owner/smtpapi/MailMessage.java \
  src/main/java/com/owner/smtpapi/MailTemplate.java \
  src/main/java/com/owner/smtpapi/MailQueue.java \
  src/main/java/com/owner/smtpapi/SendRecord.java \
  src/main/java/com/owner/smtpapi/auth/SmtpAuth.java \
  src/main/java/com/owner/smtpapi/json/MiniJson.java \
  tools/SmtpApiSelfTest.java
TMP=$(mktemp -d)
cd "$TMP"
java -cp "$OUT" com.owner.smtpapi.SmtpApiSelfTest
