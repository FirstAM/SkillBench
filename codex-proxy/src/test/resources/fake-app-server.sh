#!/bin/sh
set -eu
test "$1" = app-server
test "$CODEX_HOME" = "$(dirname "$0")/home"
test -d "$CODEX_HOME"
log="$0.log"
echo "start $$" >> "$log"
count=0
turn=0

send_result() {
    printf '{"id":%s,"result":%s}\n' "$id" "$1"
}

finish_turn() {
    current=${3:-$turn}
    input=$((current * 10))
    usage="{\"inputTokens\":$input,\"outputTokens\":$current,\"totalTokens\":$((input + current))}"
    for i in 1 2; do
        printf '{"method":"thread/tokenUsage/updated","params":{"threadId":"%s","turnId":"turn-%s","tokenUsage":{"total":%s,"last":{"inputTokens":3,"outputTokens":1}}}}\n' "$1" "$current" "$usage"
    done
    printf '{"method":"item/completed","params":{"threadId":"%s","turnId":"turn-%s","item":{"type":"agentMessage","text":"{\\"text\\":\\"%s\\",\\"calls\\":[]}"}}}\n' "$1" "$current" "$2"
    printf '{"method":"turn/completed","params":{"threadId":"%s","turn":{"id":"turn-%s","status":"completed"}}}\n' "$1" "$current"
}

while IFS= read -r line; do
    printf '%s\n' "$line" >> "$log"
    id=$(printf '%s' "$line" | sed -n 's/^{"id":\([0-9]*\),.*/\1/p')
    case "$line" in
        *'"method":"initialize"'*) send_result '{}' ;;
        *'"method":"model/list"'*)
            case "$line" in
                *'"cursor":"second"'*) send_result '{"data":[{"id":"beta"}],"nextCursor":null}' ;;
                *) send_result '{"data":[{"id":"alpha","displayName":"Alpha"},{"id":"hidden","hidden":true}],"nextCursor":"second"}' ;;
            esac ;;
        *'"method":"thread/start"'*)
            count=$((count + 1))
            send_result "{\"thread\":{\"id\":\"thread-$count\"}}" ;;
        *'"method":"thread/name/set"'*) send_result '{}' ;;
        *'"method":"thread/turns/list"'*)
            latest=turn-1
            if test -f "$0.stale"; then latest=other; fi
            send_result "{\"data\":[{\"id\":\"$latest\",\"status\":\"completed\"}]}" ;;
        *'"method":"thread/resume"'*)
            if test -f "$0.rejected"; then
                printf '{"id":%s,"error":{"code":-32600,"message":"missing"}}\n' "$id"
            else
                turn=1
                send_result '{"thread":{"id":"thread-1"}}'
            fi ;;
        *'"method":"thread/inject_items"'*)
            if test -f "$0.unsupported"; then
                printf '{"id":%s,"error":{"code":-32601,"message":"Unknown method"}}\n' "$id"
            else
                send_result '{}'
            fi ;;
        *'"method":"turn/start"'*)
            case "$line" in
                *oversized*)
                    printf '{"id":%s,"error":{"code":-32602,"message":"Input exceeds maximum length.","data":{"input_error_code":"input_too_large","actual_chars":1200000,"max_chars":1048576}}}\n' "$id"
                    continue ;;
                *invalid-effort*)
                    printf '{"id":%s,"error":{"code":-32602,"message":"Unsupported effort","data":"private"}}\n' "$id"
                    continue ;;
            esac
            tid=$(printf '%s' "$line" | sed -n 's/.*"threadId":"\([^"]*\)".*/\1/p')
            turn=$((turn + 1))
            send_result "{\"turn\":{\"id\":\"turn-$turn\"}}"
            case "$line" in
                *unauthorized*)
                    printf '{"method":"turn/completed","params":{"threadId":"%s","turn":{"id":"turn-%s","status":"failed","error":{"message":"secret response body","codexErrorInfo":{"httpConnectionFailed":{"httpStatusCode":401}}}}}}\n' "$tid" "$turn" ;;
                *no-answer*)
                    printf '{"method":"turn/completed","params":{"threadId":"%s","turn":{"id":"turn-%s","status":"completed"}}}\n' "$tid" "$turn" ;;
                *crash*) exit 12 ;;
                *"\"text\":\"hang\""*) continue ;;
                *first-turn*) first="$tid"; first_turn="$turn" ;;
                *second-turn*) finish_turn "$tid" second; finish_turn "$first" first "$first_turn" ;;
                *) finish_turn "$tid" done ;;
            esac ;;
        *'"method":"thread/unsubscribe"'*|*'"method":"turn/interrupt"'*) send_result '{}' ;;
    esac
done
