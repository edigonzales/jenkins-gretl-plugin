#!/bin/sh
set -eu

while [ ! -s /run/agent-secret/secret ]; do
    sleep 1
done

export HOME=/home/jenkins
export JENKINS_SECRET
JENKINS_SECRET=$(cat /run/agent-secret/secret)
socket_group=$(stat -c %g /var/run/docker.sock)
exec setpriv --reuid=1001 --regid=1000 --groups "$socket_group" /usr/local/bin/jenkins-agent
