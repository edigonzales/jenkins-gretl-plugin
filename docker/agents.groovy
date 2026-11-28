import jenkins.model.Jenkins
import jenkins.slaves.JnlpAgentReceiver

// These secret volumes belong to the disposable Compose controller and agents.
['gretl2', 'gretl3', 'gretl3-alt'].each { name ->
    assert Jenkins.get().getNode(name) != null
    def directory = new File("/agent-secrets/${name}")
    def temporary = new File(directory, 'secret.new')
    temporary.createNewFile()
    temporary.setReadable(false, false)
    temporary.setReadable(true, true)
    temporary.text = JnlpAgentReceiver.DATABASE.getSecretOf(name)
    java.nio.file.Files.move(temporary.toPath(), new File(directory, 'secret').toPath(),
        java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
}
