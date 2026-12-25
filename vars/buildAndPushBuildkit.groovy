def call(Map cfg = [:]) {
  String phase         = cfg.get('phase', 'both') // 'build', 'push', or 'both'
  String containerName = cfg.get('container', 'buildkit')
  String credentialsId = cfg.get('credentialsId', 'dockerhub-pat')
  String registry      = cfg.get('registry', 'docker.io')
  String namespace     = cfg.get('namespace', '') // optional override; defaults to DH_USER
  String imageName     = cfg.get('imageName')
  String tag           = cfg.get('tag', env.BUILD_NUMBER)
  String dockerfile    = cfg.get('dockerfile', 'Dockerfile')
  String contextDir    = cfg.get('contextDir', '.')
  String socketAddr    = cfg.get('socketAddr', 'unix:///run/user/1000/buildkit/buildkitd.sock')

  if (!imageName || !tag) {
    error "buildAndPushBuildkit requires 'imageName' and 'tag'"
  }
  if (!(phase in ['build', 'push', 'both'])) {
    error "Unsupported buildAndPushBuildkit phase '${phase}'. Use 'build', 'push', or 'both'."
  }

  String resolvedNs = namespace?.trim() ? namespace.trim() : ''

  container(containerName) {
    withCredentials([
      usernamePassword(credentialsId: credentialsId, usernameVariable: 'DH_USER', passwordVariable: 'DH_PAT')
    ]) {
      try {
        if (phase == 'build' || phase == 'both') {
          sh """
            set -eu
            export BUILDKIT_HOST="${socketAddr}"
            REPO_NS="${resolvedNs ?: '\${DH_USER}'}"
            FULL_IMAGE="${registry}/\${REPO_NS}/${imageName}:${tag}"
            WORK_TMP="\${WORKSPACE}/.buildkit-tmp"
            TAR_PATH="\${WORK_TMP}/${imageName}-${tag}.tar"

            mkdir -p "\${WORK_TMP}"
            rm -f "\${TAR_PATH}"

            i=0
            while [ "\$i" -lt 15 ]; do
              if buildctl --addr "\${BUILDKIT_HOST}" debug workers >/dev/null 2>&1; then
                break
              fi
              i=\$((i + 1))
              sleep 1
            done

            buildctl --addr "\${BUILDKIT_HOST}" build \\
              --frontend dockerfile.v0 \\
              --local context="${contextDir}" \\
              --local dockerfile="${contextDir}" \\
              --opt filename="${dockerfile}" \\
              --opt "build-arg:BUILD_NUMBER=${tag}" \\
              --output "type=docker,name=\${FULL_IMAGE},dest=\${TAR_PATH}"
          """
        }

        if (phase == 'push' || phase == 'both') {
          sh """
            set -eu
            export BUILDKIT_HOST="${socketAddr}"
            export DOCKER_CONFIG="\${WORKSPACE}/.buildkit-tmp/docker-config"
            REPO_NS="${resolvedNs ?: '\${DH_USER}'}"
            FULL_IMAGE="${registry}/\${REPO_NS}/${imageName}:${tag}"
            WORK_TMP="\${WORKSPACE}/.buildkit-tmp"
            TAR_PATH="\${WORK_TMP}/${imageName}-${tag}.tar"

            mkdir -p "\${DOCKER_CONFIG}"
            AUTH_B64=\$(printf '%s:%s' "\${DH_USER}" "\${DH_PAT}" | base64 | tr -d '\\n')
            printf '{"auths":{"https://index.docker.io/v1/":{"auth":"%s"}}}' "\${AUTH_B64}" > "\${DOCKER_CONFIG}/config.json"

            if command -v skopeo >/dev/null 2>&1; then
              test -f "\${TAR_PATH}"
              skopeo copy --authfile "\${DOCKER_CONFIG}/config.json" "docker-archive:\${TAR_PATH}" "docker://\${FULL_IMAGE}"
            else
              buildctl --addr "\${BUILDKIT_HOST}" build \\
                --frontend dockerfile.v0 \\
                --local context="${contextDir}" \\
                --local dockerfile="${contextDir}" \\
                --opt filename="${dockerfile}" \\
                --opt "build-arg:BUILD_NUMBER=${tag}" \\
                --output "type=image,name=\${FULL_IMAGE},push=true"
            fi
          """
        }
      } finally {
        if (phase == 'push' || phase == 'both') {
          sh '''
            rm -rf "${WORKSPACE}/.buildkit-tmp" || true
          '''
        }
      }
    }
  }
}