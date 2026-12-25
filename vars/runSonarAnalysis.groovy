def call(Map cfg = [:]) {
  String containerName = cfg.get('container', 'maven')
  String credentialsId = cfg.get('credentialsId', 'sonarqube-token')
  String hostUrl       = cfg.get('hostUrl')
  String projectKey    = cfg.get('projectKey')
  String projectName   = cfg.get('projectName', projectKey)
  String mavenRepo     = cfg.get('mavenRepo', '/cache/m2')
  String tmpWork       = cfg.get('tmpWork', '/tmp-work')
  String binaries      = cfg.get('binaries', 'target/classes')
  String jacocoPath    = cfg.get('jacocoPath', 'target/site/jacoco/jacoco.xml')
  String pluginCoord   = cfg.get('pluginCoord', 'org.sonarsource.scanner.maven:sonar-maven-plugin:5.0.0.4389:sonar')

  if (!hostUrl || !projectKey) {
    error "runSonarAnalysis requires 'hostUrl' and 'projectKey'"
  }

  container(containerName) {
    withCredentials([string(credentialsId: credentialsId, variable: 'SONAR_TOKEN')]) {
      sh """
        set -eu
        mvn -B -ntp -Dmaven.repo.local="${mavenRepo}" -Djava.io.tmpdir="${tmpWork}" \\
          ${pluginCoord} \\
          -Dsonar.host.url="${hostUrl}" \\
          -Dsonar.token="\${SONAR_TOKEN}" \\
          -Dsonar.projectKey="${projectKey}" \\
          -Dsonar.projectName="${projectName}" \\
          -Dsonar.java.binaries="${binaries}" \\
          -Dsonar.coverage.jacoco.xmlReportPaths="${jacocoPath}"
      """
    }
  }
}