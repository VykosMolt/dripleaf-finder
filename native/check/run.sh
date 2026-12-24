#!/bin/bash
# No network: only loopback exists for this server.
# run.sh <name> <seed> <x> <z> <radius> <asc|desc> <floors> : runs $MOD on a throwaway server in $LAB/ref/<name>
#   CUTS=<output of the native scan>  search those places
#   WALK=<x y z direction per line>   walk up to them on the real chunk system
#   neither                           compare <radius> random spots with the server
set -uo pipefail
L=${LAB:-/var/tmp/dripleaf-lab}; V=${V:-26.2}
MOD=${MOD:-$L/check-$V.jar}
CP=$(ls $L/lib/*.jar)
d=$L/ref/$1; rm -rf "$d"; mkdir -p "$d"
printf 'level-seed=%s\nonline-mode=false\nserver-ip=127.0.0.1\nserver-port=0\nenable-status=false\nenable-query=false\nenable-rcon=false\nmax-tick-time=-1\npause-when-empty-seconds=-1\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\nsync-chunk-writes=false\nregion-file-compression=lz4\nspawn-monsters=false\nspawn-animals=false\nwhite-list=true\n' "$2" > "$d/server.properties"
echo eula=true > "$d/eula.txt"
[ -n "${CUTS:-}" ] && echo "cuts=$CUTS" > "$d/extra"; [ -n "${WALK:-}" ] && echo "walk=$WALK" > "$d/extra"; printf 'out=%s\nx=%s\nz=%s\nradius=%s\norder=%s\nfloors=%s\nsplices=true\n' "$d/results.tsv" "$3" "$4" "$5" "$6" "$7" > "$d/search.properties"; cat "$d/extra" >> "$d/search.properties" 2>/dev/null
: > "$d/results.tsv"; s=$(date +%s)
( cd "$d" && exec unshare -rn sh -c 'ip link set lo up; exec "$@"' _ nice -n 10 taskset -c ${CPUS:-8-23} java -Xmx$((1024 + $5 / 3))M -XX:+ExitOnOutOfMemoryError -Dfabric.gameJarPath=$L/ref/server-$V.jar \
  -Dfabric.addMods="$MOD:$L/ref/standin.jar" -Ddripleaffinder.search="$d/search.properties" ${JOPTS:-} -cp "$(paste -sd: <<< "$CP")" \
  net.fabricmc.loader.impl.launch.knot.KnotServer nogui > server.log 2>&1 )
echo "$(( $(date +%s) - s )) s wall" > "$d/time"; rm -rf "$d"/{world,libraries,versions,.fabric}
