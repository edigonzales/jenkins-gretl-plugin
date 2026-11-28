#!/bin/sh
set -eu

case "$WORKSPACE" in
    /work/?*) workspace_subpath=${WORKSPACE#/work/} ;;
    *) printf '%s\n' "Der Agent-Workspace liegt ausserhalb von /work." >&2; exit 1 ;;
esac

container=
remove_container() {
    if [ -n "$container" ]; then
        docker rm -f "$container" >/dev/null 2>&1 || true
    fi
}
trap remove_container EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Values are read from the process environment by Docker and remain single values.
task=${1:-${GRETL_TASK:?}}
set --
for property in ${GRETL_PROPERTY_NAMES:-}; do
    set -- "$@" --env "$property"
done
# Jenkins withEnv removes empty variables. Pass those as explicit Docker values.
for property in ${GRETL_EMPTY_PROPERTY_NAMES:-}; do
    set -- "$@" --env "$property="
done
container=$(docker create --rm --init --name "$GRETL_CONTAINER" \
    --mount "type=volume,source=$GRETL_WORKSPACE_VOLUME,target=/workspace,volume-subpath=$workspace_subpath" \
    --workdir "/workspace/$GRETL_JOB_PATH" \
    --network "$GRETL_NETWORK" "$@" \
    --entrypoint gradle "$GRETL_IMAGE" --init-script /home/gradle/init.gradle --no-daemon "$task")
docker start --attach "$container" &
wait "$!"
