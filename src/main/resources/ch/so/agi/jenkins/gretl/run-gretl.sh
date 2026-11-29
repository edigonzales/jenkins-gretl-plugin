#!/bin/sh
set -efu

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
if [ -n "${GRETL_CPUS:-}" ]; then
    set -- "$@" --cpus "$GRETL_CPUS"
fi
if [ -n "${GRETL_MEMORY_MIB:-}" ]; then
    set -- "$@" --memory "${GRETL_MEMORY_MIB}m"
fi
for mount in ${GRETL_VOLUME_MOUNTS:-}; do
    source=${mount#type=volume,source=}
    source=${source%%,*}
    if ! docker volume inspect "$source" >/dev/null 2>&1; then
        printf '%s\n' "Das konfigurierte Docker-Volume $source ist nicht verfügbar." >&2
        exit 1
    fi
    set -- "$@" --mount "$mount"
done

if [ -n "${GRETL_PROCESSING_RUN:-}" ]; then
    attached=false
    if [ "$(docker info --format '{{.ID}}')" = "${GRETL_PROCESSING_ENGINE:?}" ]; then
        label=ch.so.agi.gretl.processing-run=$GRETL_PROCESSING_RUN
        database=$(docker container ls --no-trunc --filter "id=${GRETL_PROCESSING_CONTAINER:?}" \
            --filter "label=$label" --format '{{.ID}}')
        network=$(docker network ls --no-trunc --filter "name=^gretl-processing-net-${GRETL_PROCESSING_RUN}\$" \
            --filter "label=$label" --format '{{.ID}}')
        if [ "$database" = "$GRETL_PROCESSING_CONTAINER" ] && [ -n "$network" ]; then
            set -- "$@" --network "name=$network,gw-priority=-1"
            attached=true
        fi
    fi
    if [ "$attached" = false ]; then
        printf 'Die Processing-DB dieses Laufs ist auf diesem Agent nicht verfügbar (%s).\n' "$GRETL_PROCESSING_RUN" >&2
    fi
fi
container=$(docker create --rm --init --name "$GRETL_CONTAINER" \
    --mount "type=volume,source=$GRETL_WORKSPACE_VOLUME,target=/workspace,volume-subpath=$workspace_subpath" \
    --workdir "/workspace/$GRETL_JOB_PATH" \
    --network "$GRETL_NETWORK" "$@" \
    --entrypoint gradle "$GRETL_IMAGE" --init-script /home/gradle/init.gradle --no-daemon "$task")
docker start --attach "$container" &
wait "$!"
