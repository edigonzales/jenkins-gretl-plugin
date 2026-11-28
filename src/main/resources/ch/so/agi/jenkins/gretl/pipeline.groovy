import ch.so.agi.jenkins.gretl.GretlBuild
import ch.so.agi.jenkins.gretl.GretlFlow
import hudson.FilePath

def gretl = currentBuild.rawBuild.getAction(GretlBuild)
def launchGretl = GretlFlow.launcher()
currentBuild.displayName = "#${currentBuild.number} · ${gretl.jobName}"
timeout(time: gretl.timeoutMinutes, unit: 'MINUTES') {
    node(gretl.nodeLabel) {
        try {
            deleteDir()
            stage('Jobdateien laden') {
                checkout(scm: gretl.checkout(), changelog: false, poll: false)
            }
            if (gretl.uploadId != null) {
                stage('Eingaben bereitstellen') {
                    gretl.stageUploads(getContext(FilePath))
                }
            }
            withEnv([
                "GRETL_CONTAINER=gretl-${UUID.randomUUID()}",
                "GRETL_IMAGE=${gretl.image}",
                "GRETL_JOB_PATH=${gretl.jobPath}"
            ] + gretl.parameterEnvironment()) {
                for (def step : gretl.definition.steps) {
                    stage(step.name) {
                        withEnv(["GRETL_TASK=${step.task}"]) {
                            sh(label: step.name, script: launchGretl)
                        }
                    }
                }
            }
            if (gretl.definition.artifacts) {
                stage('Ergebnisse sichern') {
                    for (def artifact : gretl.definition.artifacts) {
                        archiveArtifacts artifacts: "${gretl.jobPath}/${artifact}", followSymlinks: false
                    }
                }
            }
        } finally {
            deleteDir()
        }
    }
}
