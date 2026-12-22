#!/usr/bin/env bash
# How fast is the exchange?
#   bench/run.sh engine                 only the matching engine: no Kafka, no database
#   bench/run.sh exchange [rates] [s]   the whole path, HTTP to ledger, on a separate copy of the exchange
#                                       e.g. bench/run.sh exchange 100,200,400 20
set -euo pipefail
cd "$(dirname "$0")/.."
[ -x /usr/libexec/java_home ] && export JAVA_HOME=$(/usr/libexec/java_home -v 21)
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}java
CP="bench/target/classes:bench/target/lib/*"
RUN=bench/.run
STACK=(docker compose -f bench/stack/compose.yaml)

engine() {
  mvn -q -B package -DskipTests -pl bench -am
  "$JAVA" -cp "$CP" org.openjdk.jmh.Main EngineBenchmark -v SILENT -rf text -rff "$RUN/engine.txt" > /dev/null
  cat "$RUN/engine.txt"
  # for the speed page
  awk '/EngineBenchmark/ {split($1, n, "."); printf "%s\"%s\": %d", (c++ ? ", " : "{"), n[2], $4} END {print "}"}' "$RUN/engine.txt" > web/public/engine-test.json
  echo; echo "100,000 orders per second for 10 s, time until an order is handled, per garbage collector:"
  for gc in Serial G1 Z; do
    "$JAVA" -Xmx256m -XX:+Use${gc}GC -cp "$CP" com.stocks.bench.EngineLatency 100000 10 "$gc"
  done
}

start() { # name, port, then settings as ENV=value. Spring reads them: SERVER_PORT overrides server.port.
  local name=$1 port=$2; shift 2
  cp "$name"/target/"$name"-*-SNAPSHOT.jar "$RUN/$name.jar"
  env SERVER_PORT="$port" SPRING_KAFKA_BOOTSTRAP_SERVERS=localhost:19092 \
    SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWK_SET_URI=http://localhost:9084/.well-known/jwks.json "$@" \
    nohup "$JAVA" -Xmx256m ${JVM_EXTRA:-} -jar "$RUN/$name.jar" > "$RUN/$name.log" 2>&1 &
  echo $! >> "$RUN/pids"
  for _ in $(seq 80); do curl -sf "localhost:$port/actuator/health" > /dev/null && return; sleep 0.5; done
  echo "$name did not start, see $RUN/$name.log"; exit 1
}

clean_up() { # only what this script started
  [ -f "$RUN/pids" ] && while read -r pid; do kill "$pid" 2>/dev/null || true; done < "$RUN/pids"
  rm -f "$RUN/pids"
  "${STACK[@]}" down -v > /dev/null 2>&1 || true
}

exchange() {
  # mkdir either creates it or fails, never both at once. Two tests would share one stack and tear it down for each other.
  mkdir "$RUN/lock" 2>/dev/null || { echo "another load test is running (if not: rmdir $RUN/lock)"; exit 1; }
  trap 'clean_up; rmdir "$RUN/lock"' EXIT
  mvn -q -B package -DskipTests -pl bench,auth-service,ledger-service,engine-service,order-service -am
  echo "starting a separate exchange..."
  "${STACK[@]}" up -d --wait 2> /dev/null
  local db=jdbc:mysql://localhost:13306
  start auth-service 9084 SPRING_DATASOURCE_URL=$db/auth
  start ledger-service 9083 SPRING_DATASOURCE_URL=$db/ledger
  start engine-service 9082
  start order-service 9081 SPRING_DATASOURCE_URL=$db/orders LEDGER_BASE_URL=http://localhost:9083
  "$JAVA" -Xmx512m -cp "$CP" com.stocks.bench.ExchangeLoad auth=http://localhost:9084 ledger=http://localhost:9083 \
    orders=http://localhost:9081 kafka=localhost:19092 rates="${1:-100,200,400,800}" seconds="${2:-20}" out=web/public/load-test.json
}

mkdir -p "$RUN"
case "${1:-}" in
  engine) engine ;;
  exchange) shift; exchange "$@" ;;
  *) sed -n '2,5p' "$0"; exit 1 ;;
esac
