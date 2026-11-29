#!/bin/sh
set -eu
set +x

run=${GRETL_PROCESSING_RUN:?}
if ! printf '%s\n' "$run" | grep -Eq '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$'; then
    printf '%s\n' 'Ungültige Laufkennung für die Processing-DB.' >&2
    exit 1
fi
database=gretl-processing-db-$run
network=gretl-processing-net-$run
volume=gretl-processing-data-$run
label=ch.so.agi.gretl.processing-run=$run

engine=$(docker info --format '{{.ID}}')
if [ "$engine" != "${GRETL_PROCESSING_ENGINE:?}" ]; then
    printf 'Der Docker-Daemon der Processing-DB ist auf diesem Agent nicht verfügbar (%s).\n' "$run" >&2
    exit 1
fi

find_network() {
    docker network ls --no-trunc --filter "name=^${network}\$" "$@" --format '{{.ID}}'
}

find_volume() {
    docker volume ls --filter "name=^${volume}\$" "$@" --format '{{.Name}}'
}

find_container() {
    docker container ls --all --no-trunc --filter "name=^/${database}\$" \
        --filter "label=$label" --format '{{.ID}}'
}

absent() {
    remaining=$("$@") && [ -z "$remaining" ]
}

case ${GRETL_PROCESSING_OPERATION:?} in
    start)
        existing_network=$(find_network)
        existing_volume=$(find_volume)
        if [ -n "$existing_network" ] || [ -n "$existing_volume" ]; then
            printf 'Netz oder Volume für die Processing-DB ist bereits vorhanden (%s).\n' "$run" >&2
            exit 1
        fi
        network_id=$(docker network create --internal --label "$label" "$network")
        docker volume create --label "$label" "$volume" >/dev/null
        owned_volume=$(find_volume --filter "label=$label")
        if [ "$owned_volume" != "$volume" ]; then
            printf 'Volume der Processing-DB gehört nicht zu diesem Lauf (%s).\n' "$run" >&2
            exit 1
        fi
        : "${POSTGRES_USER:?}" "${POSTGRES_PASSWORD:?}"
        container=$(docker container create --rm --name "$database" --label "$label" --network "$network_id" \
            --mount "type=volume,source=$volume,target=/var/lib/postgresql/data" \
            --env POSTGRES_USER --env POSTGRES_PASSWORD --env POSTGRES_DB=processing "${GRETL_PROCESSING_IMAGE:?}")
        docker container start "$container" >/dev/null
        while ! docker exec "$container" pg_isready -q -h 127.0.0.1 -t 1 -U "$POSTGRES_USER" -d processing; do
            if [ "$(docker container inspect --format '{{.State.Running}}' "$container" 2>/dev/null)" != true ]; then
                printf 'Der Container der Processing-DB wurde vor der Bereitschaft beendet (%s).\n' "$run" >&2
                exit 1
            fi
            sleep 1
        done
        printf '%s\n' "$container"
        ;;
    remove)
        status=0
        if container=$(find_container); then
            if [ -n "$container" ]; then
                if [ -z "${GRETL_PROCESSING_CONTAINER:-}" ] || [ "$container" = "$GRETL_PROCESSING_CONTAINER" ]; then
                    docker container rm -f -v "$container" >/dev/null || absent find_container || status=1
                else
                    printf 'Unerwarteter Container der Processing-DB (%s).\n' "$container" >&2
                    status=1
                fi
            fi
        else
            status=1
        fi
        if owned_volume=$(find_volume --filter "label=$label"); then
            if [ -n "$owned_volume" ]; then
                docker volume rm "$owned_volume" >/dev/null || absent find_volume --filter "label=$label" || status=1
            fi
        else
            status=1
        fi
        if network_id=$(find_network --filter "label=$label"); then
            if [ -n "$network_id" ]; then
                docker network rm "$network_id" >/dev/null || absent find_network --filter "label=$label" || status=1
            fi
        else
            status=1
        fi
        exit "$status"
        ;;
    *)
        printf '%s\n' 'Unbekannte Aktion für die Processing-DB.' >&2
        exit 1
        ;;
esac
