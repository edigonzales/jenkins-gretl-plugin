# syntax=docker/dockerfile:1
FROM docker:29.1.4-cli@sha256:06a1ee7af01fecf797268686773f20d1410a8ef4da497144bd08001011b1fffa AS cli
FROM jenkins/inbound-agent:jdk21@sha256:38be636e3564556ded40bf0a1bcac52fd5c10e18e45997094cb4819e7bef6234
USER root
RUN usermod -u 1001 jenkins && install -d -o jenkins -g jenkins /work /demo-shared
COPY --chown=jenkins:jenkins docker/shared-input.txt /demo-shared/input.txt
COPY --from=cli /usr/local/bin/docker /usr/local/bin/docker
COPY docker/agent.sh /usr/local/bin/gretl-agent
ENTRYPOINT ["/usr/local/bin/gretl-agent"]
