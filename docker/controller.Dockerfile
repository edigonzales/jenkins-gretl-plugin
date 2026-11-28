# syntax=docker/dockerfile:1
FROM maven:3.9.15-eclipse-temurin-21@sha256:d6e32a254897415a445654a3c43c30fbc731a4d946cf5c66d1cb9184141c20c1 AS build
WORKDIR /src
COPY pom.xml ./
COPY src/ src/
COPY schema/ schema/
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp clean verify

FROM jenkins/jenkins:2.580.3-jdk21@sha256:161ec15b027ea80911256552191034bf2aaede1aa39dd06ca1fef60d9b585be5
COPY docker/plugins.txt /usr/share/jenkins/plugins.txt
RUN jenkins-plugin-cli --latest false -f /usr/share/jenkins/plugins.txt
USER root
RUN install -d -o jenkins -g jenkins /agent-secrets/gretl2 /agent-secrets/gretl3 /agent-secrets/gretl3-alt
USER jenkins
COPY --chown=jenkins:jenkins --from=build /src/target/jenkins-gretl.hpi /usr/share/jenkins/ref/plugins/jenkins-gretl.jpi.override
COPY --chown=jenkins:jenkins docker/jenkins.yaml /usr/share/jenkins/jenkins.yaml
COPY --chown=jenkins:jenkins docker/agents.groovy /usr/share/jenkins/ref/init.groovy.d/agents.groovy.override
