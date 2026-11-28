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

# The trusted pipeline supplies the validated Gradle task as data.
if [ "$#" -eq 0 ]; then
    set -- "$GRETL_TASK"
fi
container=$(docker create --rm --init --name "$GRETL_CONTAINER" \
    --mount "type=volume,source=$GRETL_WORKSPACE_VOLUME,target=/workspace,volume-subpath=$workspace_subpath" \
    --workdir "/workspace/$GRETL_JOB_PATH" \
    --network "$GRETL_NETWORK" \
    --entrypoint gradle "$GRETL_IMAGE" --init-script /home/gradle/init.gradle --no-daemon "$@")
docker start --attach "$container" &
wait "$!"
