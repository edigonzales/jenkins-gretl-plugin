FROM jenkins/inbound-agent:jdk21@sha256:38be636e3564556ded40bf0a1bcac52fd5c10e18e45997094cb4819e7bef6234
USER root
RUN install -d -o jenkins -g jenkins /srv
USER jenkins
COPY demo/ /demo/
COPY docker/git-fixture.sh /opt/git-fixture.sh
ENTRYPOINT ["/bin/sh", "/opt/git-fixture.sh"]
