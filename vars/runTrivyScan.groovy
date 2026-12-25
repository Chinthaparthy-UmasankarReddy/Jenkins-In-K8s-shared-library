def call(Map cfg = [:]) {
  String mode          = cfg.get('mode', 'fs') // 'fs' or 'image'
  String containerName = cfg.get('container', 'trivy')
  String cacheDir      = cfg.get('cacheDir', '/cache/trivy')
  String tmpWork       = cfg.get('tmpWork', '/tmp-work')
  String severity      = cfg.get('severity', 'HIGH,CRITICAL')
  String scanners      = cfg.get('scanners', 'vuln,secret,misconfig')
  String targetPath    = cfg.get('targetPath', '.')
  String artifactName  = cfg.get('artifactName', '')
  String tag           = cfg.get('tag', env.BUILD_NUMBER)

  container(containerName) {
    if (mode == 'fs') {
      sh """
        set -eu
        mkdir -p "${cacheDir}" "${tmpWork}"
        trivy fs \\
          --cache-dir "${cacheDir}" \\
          --scanners "${scanners}" \\
          --severity "${severity}" \\
          --exit-code 1 \\
          --format table \\
          "${targetPath}"
      """
    } else if (mode == 'image') {
      if (!artifactName || !tag) {
        error "runTrivyScan(mode: 'image') requires 'artifactName' and 'tag'"
      }
      sh """
        set -eu
        TAR_PATH="\${WORKSPACE}/.buildkit-tmp/${artifactName}-${tag}.tar"
        test -f "\${TAR_PATH}"
        trivy image \\
          --cache-dir "${cacheDir}" \\
          --input "\${TAR_PATH}" \\
          --severity "${severity}" \\
          --exit-code 1 \\
          --format table
      """
    } else {
      error "Unsupported runTrivyScan mode '${mode}'. Use 'fs' or 'image'."
    }
  }
}