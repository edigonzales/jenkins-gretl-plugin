import ch.so.agi.jenkins.gretl.GretlBuild
import ch.so.agi.jenkins.gretl.GretlFlow
import hudson.FilePath
import java.time.Instant
import org.jenkinsci.plugins.workflow.steps.FlowInterruptedException
import org.jenkinsci.plugins.workflow.steps.TimeoutStepExecution.ExceededTimeout
import org.jenkinsci.plugins.workflow.support.steps.input.Rejection

def gretl = currentBuild.rawBuild.getAction(GretlBuild)
currentBuild.displayName = "#${currentBuild.number} · ${gretl.jobName}"
def processing = gretl.processingDatabaseImage == null ? null : [run: gretl.formId, engine: null, container: null]
def outcome = 'FAILURE'
boolean timedOut = false
boolean completed = false
try {
    try {
        timeout(time: gretl.timeoutMinutes, unit: 'MINUTES') {
            if (gretl.lockResources.isEmpty()) {
                executeGretl(gretl, processing)
            } else {
                lock(resource: gretl.lockResources[0], extra: gretl.lockResources.drop(1).collect { [resource: it] }) {
                    executeGretl(gretl, processing)
                }
            }
        }
        completed = currentBuild.currentResult == 'SUCCESS'
    } finally {
        if (processing?.engine) {
            try {
                stage('Processing-DB aufräumen') {
                    timeout(time: 2, unit: 'MINUTES') {
                        node(gretl.nodeLabel) {
                            withEnv(processingEnvironment(processing) + ['GRETL_PROCESSING_OPERATION=remove']) {
                                sh(label: 'Processing-DB entfernen', script: GretlFlow.processingDatabaseLauncher())
                            }
                        }
                    }
                }
            } catch (Exception failure) {
                def message = 'Die Bereinigung der Processing-DB konnte nicht bestätigt werden. ' +
                    "Prüfe Container gretl-processing-db-${processing.run}, Volume gretl-processing-data-${processing.run} " +
                    "und Netz gretl-processing-net-${processing.run} auf Docker-Daemon ${processing.engine}."
                if (completed) {
                    if (failure instanceof FlowInterruptedException && failure.isActualInterruption()) {
                        echo message
                        throw failure
                    }
                    error(message)
                }
                echo message
            }
        }
    }
    outcome = currentBuild.currentResult
} catch (FlowInterruptedException interrupted) {
    outcome = interrupted.result.toString()
    timedOut = interrupted.causes.any { it instanceof ExceededTimeout }
    throw interrupted
} finally {
    def recipients = gretl.notificationRecipients(outcome, timedOut)
    if (recipients) {
        try {
            timeout(time: 30, unit: 'SECONDS') {
                mail(to: recipients, subject: "GRETL · ${outcome}",
                    body: "${gretl.jobName}\nBranch: ${gretl.branch}\nErgebnis: ${outcome}\n${env.BUILD_URL ?: ''}")
            }
        } catch (Exception failure) {
            if (failure instanceof FlowInterruptedException && failure.isActualInterruption()) {
                throw failure
            }
            echo 'Die GRETL-E-Mail konnte nicht gesendet werden.'
        }
    }
}

def executeGretl(gretl, processing) {
    def restore = null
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
            process(gretl, processing, tasks, restore,
                [checkpoint: checkpoint, artifacts: review.artifacts])
        }
        tasks.clear()
        while (reviewDecision(step.name, review, index, round) == 'repeat') {
            round++
            def nextCheckpoint = checkpointAt(review, index, round)
            process(gretl, processing, review.repeat, checkpoint,
                [checkpoint: nextCheckpoint, artifacts: review.artifacts])
            checkpoint = nextCheckpoint
        }
        restore = checkpoint
    }
    if (tasks || gretl.definition.artifacts) {
        process(gretl, processing, tasks, restore, [artifacts: gretl.definition.artifacts])
    }
}

def checkpointAt(review, index, round) {
    return review.checkpoint ? [name: "gretl-${index}-${round}".toString(), files: review.checkpoint] : null
}

def process(gretl, processing, tasks, restore, save) {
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
                if (processing == null) {
                    withEnv(environment) { runTasks(tasks) }
                } else {
                    if (processing.engine == null) {
                        startProcessing(gretl, processing)
                    }
                    def databaseUrl = "jdbc:postgresql://gretl-processing-db-${processing.run}:5432/processing"
                    withCredentials([usernamePassword(credentialsId: gretl.databaseCredentialsId,
                        usernameVariable: 'ORG_GRADLE_PROJECT_dbUserProcessing',
                        passwordVariable: 'ORG_GRADLE_PROJECT_dbPwdProcessing')]) {
                        withEnv(environment + processingEnvironment(processing)
                                + ["ORG_GRADLE_PROJECT_dbUriProcessing=${databaseUrl}"]) {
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

def processingEnvironment(processing) {
    return [
        "GRETL_PROCESSING_RUN=${processing.run}",
        "GRETL_PROCESSING_ENGINE=${processing.engine}",
        "GRETL_PROCESSING_CONTAINER=${processing.container ?: ''}"
    ]
}

def startProcessing(gretl, processing) {
    stage('Processing-DB starten') {
        timeout(time: 90, unit: 'SECONDS') {
            def engine = sh(label: 'Docker-Daemon identifizieren', script: "docker info --format '{{.ID}}'",
                returnStdout: true).trim()
            if (!engine) {
                error('Der Docker-Daemon für die Processing-DB konnte nicht identifiziert werden.')
            }
            processing.engine = engine
            withEnv(processingEnvironment(processing) + ['GRETL_PROCESSING_OPERATION=start',
                    "GRETL_PROCESSING_IMAGE=${gretl.processingDatabaseImage}"]) {
                withCredentials([usernamePassword(credentialsId: gretl.databaseCredentialsId,
                    usernameVariable: 'POSTGRES_USER', passwordVariable: 'POSTGRES_PASSWORD')]) {
                    processing.container = sh(label: 'PostGIS bereitstellen', script: GretlFlow.processingDatabaseLauncher(),
                        returnStdout: true).trim()
                    if (!processing.container.matches('[0-9a-f]{64}')) {
                        error('Der Container der Processing-DB konnte nicht identifiziert werden.')
                    }
                }
            }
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
