def call(Map cfg = [:]) {
  String containerName = cfg.get('container', 'maven')
  String credentialsId = cfg.get('credentialsId', 'github-pat')
  String repoUrl       = cfg.get('repoUrl')
  String branch        = cfg.get('branch')
  String manifestPath  = cfg.get('manifestPath')
  String registry      = cfg.get('registry', 'docker.io')
  String namespace     = cfg.get('namespace', '') // optional; falls back to GH_USER if empty
  String imageName     = cfg.get('imageName')
  String tag           = cfg.get('tag', env.BUILD_NUMBER)
  String gitUserName   = cfg.get('gitUserName', 'Jenkins CI')
  String gitUserEmail  = cfg.get('gitUserEmail', 'jenkins-ci@local.invalid')

  if (!repoUrl || !branch || !manifestPath || !imageName || !tag) {
    error "updateGitopsManifest requires 'repoUrl', 'branch', 'manifestPath', 'imageName', and 'tag'"
  }

  container(containerName) {
    withCredentials([
      usernamePassword(credentialsId: credentialsId, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')
    ]) {
      try {
        sh """
          set -eu
          unset GIT_DIR GIT_WORK_TREE || true

          REPO_NS="${namespace ?: '\${GH_USER}'}"
          NEW_IMAGE="${registry}/\${REPO_NS}/${imageName}:${tag}"
          AUTH_URL=\$(printf '%s' "${repoUrl}" | sed "s#https://#https://\${GH_USER}:\${GH_TOKEN}@#")
          PUSH_DIR="\${WORKSPACE}/.git-push-tmp"

          test -f "\${WORKSPACE}/${manifestPath}"
          grep -q "${registry}/.*/${imageName}:" "\${WORKSPACE}/${manifestPath}"
          sed -i -E "s|(^[[:space:]]*image:[[:space:]]*)${registry}/[^/[:space:]]+/${imageName}:[^[:space:]]+|\\\\1\${NEW_IMAGE}|g" "\${WORKSPACE}/${manifestPath}"

          rm -rf "\${PUSH_DIR}"
          git clone --depth 1 -b "${branch}" "\${AUTH_URL}" "\${PUSH_DIR}"

          mkdir -p "\$(dirname "\${PUSH_DIR}/${manifestPath}")"
          cp "\${WORKSPACE}/${manifestPath}" "\${PUSH_DIR}/${manifestPath}"

          git -C "\${PUSH_DIR}" config user.name "${gitUserName}"
          git -C "\${PUSH_DIR}" config user.email "${gitUserEmail}"

          if git -C "\${PUSH_DIR}" diff --quiet -- "${manifestPath}"; then
            echo "Manifest already at \${NEW_IMAGE}; skipping commit."
            exit 0
          fi

          git -C "\${PUSH_DIR}" add "${manifestPath}"
          git -C "\${PUSH_DIR}" commit -m "chore(gitops): promote ${imageName} to ${tag}"
          git -C "\${PUSH_DIR}" push "\${AUTH_URL}" "HEAD:${branch}"
        """
      } finally {
        sh 'rm -rf "${WORKSPACE}/.git-push-tmp" || true'
      }
    }
  }
}