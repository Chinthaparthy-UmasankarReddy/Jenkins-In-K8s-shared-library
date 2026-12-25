def call(Map cfg = [:]) {
  String containerName = cfg.get('container', 'maven')
  String mavenRepo     = cfg.get('mavenRepo', '/cache/m2')
  String tmpWork       = cfg.get('tmpWork', '/tmp-work')
  String goals         = cfg.get('goals', 'clean verify')
  String extraArgs     = cfg.get('extraArgs', '')
  String reportGlob    = cfg.get('reportGlob', '**/target/surefire-reports/*.xml,**/target/failsafe-reports/*.xml')

  container(containerName) {
    try {
      sh """
        set -eu
        mkdir -p "${mavenRepo}" "${tmpWork}"
        mvn -B -ntp -Dmaven.repo.local="${mavenRepo}" -Djava.io.tmpdir="${tmpWork}" ${extraArgs} ${goals}
      """
    } finally {
      archiveArtifacts artifacts: reportGlob, allowEmptyArchive: true
    }
  }
}