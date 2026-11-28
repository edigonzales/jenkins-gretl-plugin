import ch.so.agi.jenkins.gretl.GretlBuild
import ch.so.agi.jenkins.gretl.GretlDatabase
import ch.so.agi.jenkins.gretl.GretlFlow
import hudson.FilePath
import java.time.Instant
import org.jenkinsci.plugins.workflow.steps.FlowInterruptedException
import org.jenkinsci.plugins.workflow.steps.TimeoutStepExecution.ExceededTimeout
import org.jenkinsci.plugins.workflow.support.steps.input.Rejection

def gretl = currentBuild.rawBuild.getAction(GretlBuild)
currentBuild.displayName = "#${currentBuild.number} · ${gretl.jobName}"
def outcome = 'FAILURE'
try {
    timeout(time: gretl.timeoutMinutes, unit: 'MINUTES') {
        if (gretl.lockResource == null) {
            executeGretl(gretl)
        } else {
            lock(candidates: [gretl.lockResource]) {
                executeGretl(gretl)
            }
        }
    }
    outcome = currentBuild.currentResult
} catch (FlowInterruptedException interrupted) {
    outcome = interrupted.result.toString()
    throw interrupted
} finally {
    if (gretl.notificationTo != null) {
        try {
            timeout(time: 30, unit: 'SECONDS') {
                mail(to: gretl.notificationTo, subject: "GRETL · ${outcome}",
                    body: "${gretl.jobName}\n${env.BUILD_URL ?: ''}")
            }
        } catch (Exception failure) {
            if (failure instanceof FlowInterruptedException && failure.isActualInterruption()) {
                throw failure
            }
            echo 'Die GRETL-E-Mail konnte nicht gesendet werden.'
        }
    }
}

def executeGretl(gretl) {
    def databaseUrl = GretlDatabase.prepare(currentBuild.rawBuild)
    def restore = null
    boolean reviewed = false
    def tasks = []
    int index = 0
    for (def step : gretl.definition.steps) {
        index++
        if (step.task) {
            tasks.add(step)
            continue
        }
        def review = step.review
        int round = 1
        def checkpoint = checkpointAt(review, index, round)
        if (tasks || checkpoint || review.artifacts) {
            process(gretl, databaseUrl, tasks, restore, reviewed,
                [checkpoint: checkpoint, artifacts: review.artifacts])
        }
        tasks.clear()
        reviewed = true
        while (reviewDecision(step.name, review, index, round) == 'repeat') {
            round++
            def nextCheckpoint = checkpointAt(review, index, round)
            process(gretl, databaseUrl, review.repeat, checkpoint, reviewed,
                [checkpoint: nextCheckpoint, artifacts: review.artifacts])
            checkpoint = nextCheckpoint
        }
        restore = checkpoint
    }
    if (tasks || gretl.definition.artifacts) {
        process(gretl, databaseUrl, tasks, restore, reviewed, [artifacts: gretl.definition.artifacts])
    }
}

def checkpointAt(review, index, round) {
    return review.checkpoint ? [name: "gretl-${index}-${round}".toString(), files: review.checkpoint] : null
}

def process(gretl, databaseUrl, tasks, restore, reviewed, save) {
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
            if (restore != null) {
                dir(gretl.jobPath) {
                    GretlBuild.validateCheckpointDestination(getContext(FilePath), restore.files)
                    unstash restore.name
                }
            }
            if (tasks) {
                def environment = [
                    "GRETL_CONTAINER=gretl-${UUID.randomUUID()}",
                    "GRETL_IMAGE=${gretl.image}",
                    "GRETL_JOB_PATH=${gretl.jobPath}"
                ] + gretl.resourceEnvironment() + gretl.parameterEnvironment()
                if (databaseUrl == null) {
                    withEnv(environment) { runTasks(tasks) }
                } else {
                    if (reviewed) {
                        stage('Verarbeitungsdaten prüfen') {
                            GretlDatabase.requireProcessingState(currentBuild.rawBuild)
                        }
                    }
                    withEnv(environment + ["ORG_GRADLE_PROJECT_dbUriProcessing=${databaseUrl}"]) {
                        withCredentials([usernamePassword(credentialsId: gretl.databaseCredentialsId,
                            usernameVariable: 'ORG_GRADLE_PROJECT_dbUserProcessing',
                            passwordVariable: 'ORG_GRADLE_PROJECT_dbPwdProcessing')]) {
                            runTasks(tasks)
                        }
                    }
                }
            }
            if (save.checkpoint != null) {
                stage('Arbeitsstand sichern') {
                    dir(gretl.jobPath) {
                        GretlBuild.validateCheckpoint(getContext(FilePath), save.checkpoint.files)
                        stash name: save.checkpoint.name, includes: save.checkpoint.files.join(','), useDefaultExcludes: false
                    }
                }
            }
            if (save.artifacts) {
                stage('Ergebnisse sichern') {
                    for (def artifact : save.artifacts) {
                        archiveArtifacts artifacts: "${gretl.jobPath}/${artifact}", followSymlinks: false
                    }
                }
            }
        } finally {
            deleteDir()
        }
    }
}

def runTasks(tasks) {
    def launcher = GretlFlow.launcher()
    for (def step : tasks) {
        stage(step.name) {
            withEnv(["GRETL_TASK=${step.task}"]) {
                sh(label: step.name, script: launcher)
            }
        }
    }
}

def reviewDecision(name, review, index, round) {
    stage("${name} · Runde ${round}") {
        def parameters = []
        if (review.repeat) {
            parameters.add(choice(name: 'gretlDecision', choices: ['approve', 'repeat'],
                description: 'Freigeben oder die konfigurierte Prüfung erneut ausführen.'))
        }
        if (review.comment) {
            parameters.add(string(name: 'gretlComment', defaultValue: '', description: 'Kommentar'))
        }
        def answer
        try {
            answer = timeout(time: review.timeoutSeconds, unit: 'SECONDS') {
                input(id: "GretlReview${index}Round${round}", message: review.message,
                    submitter: review.submitters.join(','), submitterParameter: 'gretlApprover',
                    ok: 'Freigeben', cancel: 'Abbrechen', parameters: parameters)
            }
        } catch (FlowInterruptedException interrupted) {
            if (interrupted.causes.any { it instanceof ExceededTimeout }) {
                echo "Freigabefrist abgelaufen · ${Instant.now()}"
            }
            for (def cause : interrupted.causes) {
                if (cause instanceof Rejection) {
                    echo "Freigabe abgebrochen · ${cause.user?.id ?: 'unbekannt'} · ${Instant.ofEpochMilli(cause.timestamp)}"
                }
            }
            throw interrupted
        }
        def decision = answer instanceof Map && answer.gretlDecision == 'repeat' ? 'repeat' : 'approve'
        def person = answer instanceof Map ? answer.gretlApprover : answer
        def comment = answer instanceof Map && answer.gretlComment ? " · Kommentar ${answer.gretlComment}" : ''
        echo "${decision == 'repeat' ? 'Erneut prüfen' : 'Freigegeben'} · ${person} · ${Instant.now()}${comment}"
        return decision
    }
}
