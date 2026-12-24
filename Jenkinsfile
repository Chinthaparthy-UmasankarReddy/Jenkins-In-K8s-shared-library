pipeline {
  agent {
    label 'k8s-devsecops'
  }

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '15'))
  }

  environment {
    IMAGE_NAME      = 'uma-devsecops-demo'
    MANIFEST_PATH   = 'k8s/uma-devsecops-demo.yaml'
    GIT_BRANCH_NAME = 'Dev'
    MAVEN_OPTS      = '-Dmaven.repo.local=/cache/m2 -Djava.io.tmpdir=/tmp-work'
    TRIVY_CACHE     = '/cache/trivy'
    TMPDIR          = '/tmp-work'
  }

  stages {
    stage('Maven Build & Test') {
      steps {
        container('maven') {
          sh '''
            set -eu
            mkdir -p /cache/m2 /tmp-work
            mvn -B -ntp clean verify
          '''
        }
      }
      post {
        always {
          archiveArtifacts artifacts: '**/target/surefire-reports/*.xml,**/target/failsafe-reports/*.xml', allowEmptyArchive: true
        }
      }
    }

    stage('Trivy FS Scan') {
      steps {
        container('trivy') {
          sh '''
            set -eu
            mkdir -p "${TRIVY_CACHE}" /tmp-work
            trivy fs \
              --cache-dir "${TRIVY_CACHE}" \
              --scanners vuln,secret,misconfig \
              --severity HIGH,CRITICAL \
              --exit-code 1 \
              --format table \
              .
          '''
        }
      }
    }

    stage('BuildKit Build (Local Tar)') {
      steps {
        container('buildkit') {
          withCredentials([usernamePassword(
            credentialsId: 'DOCKERHUB_CREDS',
            usernameVariable: 'DH_USER',
            passwordVariable: 'DH_PAT'
          )]) {
            sh '''
              set -eu
              export BUILDKIT_HOST="unix:///run/user/1000/buildkit/buildkitd.sock"
              TAG="${BUILD_NUMBER}"
              FULL_IMAGE="docker.io/${DH_USER}/${IMAGE_NAME}:${TAG}"
              WORK_TMP="${WORKSPACE}/.buildkit-tmp"
              TAR_PATH="${WORK_TMP}/${IMAGE_NAME}-${TAG}.tar"

              mkdir -p "${WORK_TMP}"
              rm -f "${TAR_PATH}"

              i=0
              while [ "$i" -lt 15 ]; do
                if buildctl --addr "${BUILDKIT_HOST}" debug workers >/dev/null 2>&1; then
                  break
                fi
                i=$((i + 1))
                sleep 1
              done

              buildctl --addr "${BUILDKIT_HOST}" build \
                --frontend dockerfile.v0 \
                --local context=. \
                --local dockerfile=. \
                --opt filename=Dockerfile \
                --opt "build-arg:BUILD_NUMBER=${TAG}" \
                --output "type=docker,name=${FULL_IMAGE},dest=${TAR_PATH}"
            '''
          }
        }
      }
    }

    stage('Push Image to Docker Hub') {
      steps {
        container('buildkit') {
          withCredentials([usernamePassword(
            credentialsId: 'DOCKERHUB_CREDS',
            usernameVariable: 'DH_USER',
            passwordVariable: 'DH_PAT'
          )]) {
            sh '''
              set -eu
              export BUILDKIT_HOST="unix:///run/user/1000/buildkit/buildkitd.sock"
              DOCKER_CFG="${HOME}/.docker/config.json"
              TAG="${BUILD_NUMBER}"
              FULL_IMAGE="docker.io/${DH_USER}/${IMAGE_NAME}:${TAG}"
              WORK_TMP="${WORKSPACE}/.buildkit-tmp"
              TAR_PATH="${WORK_TMP}/${IMAGE_NAME}-${TAG}.tar"

              mkdir -p "${HOME}/.docker"
              AUTH_B64=$(printf '%s:%s' "${DH_USER}" "${DH_PAT}" | base64 | tr -d '\n')
              printf '{"auths":{"https://index.docker.io/v1/":{"auth":"%s"}}}' "${AUTH_B64}" > "${DOCKER_CFG}"

              if command -v skopeo >/dev/null 2>&1; then
                skopeo copy --dest-creds "${DH_USER}:${DH_PAT}" "docker-archive:${TAR_PATH}" "docker://${FULL_IMAGE}"
              else
                buildctl --addr "${BUILDKIT_HOST}" build \
                  --frontend dockerfile.v0 \
                  --local context=. \
                  --local dockerfile=. \
                  --opt filename=Dockerfile \
                  --opt "build-arg:BUILD_NUMBER=${TAG}" \
                  --output "type=image,name=${FULL_IMAGE},push=true"
              fi
            '''
          }
        }
      }
      post {
        always {
          container('buildkit') {
            sh '''
              rm -f "${HOME}/.docker/config.json" || true
              rm -rf "${WORKSPACE}/.buildkit-tmp" || true
            '''
          }
        }
      }
    }
    stage('Update Manifest Tag (GitOps)') {
      steps {
        container('maven') {
          withCredentials([
            usernamePassword(
              credentialsId: 'DOCKERHUB_CREDS',
              usernameVariable: 'DH_USER',
              passwordVariable: 'DH_PAT'
            ),
            usernamePassword(
              credentialsId: 'github-pat',
              usernameVariable: 'GH_USER',
              passwordVariable: 'GH_TOKEN'
            )
          ]) {
            sh '''
              set -eu
              TAG="${BUILD_NUMBER}"
              DH_USER="umasankar33"
              NEW_IMAGE="docker.io/${DH_USER}/${IMAGE_NAME}:${TAG}"
              REPO_URL="https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git"

              test -f "${MANIFEST_PATH}"

              grep -q "docker.io/.*/${IMAGE_NAME}:" "${MANIFEST_PATH}"
              sed -i -E "s|(^[[:space:]]*image:[[:space:]]*)docker\\.io/[^/[:space:]]+/${IMAGE_NAME}:[^[:space:]]+|\\1${NEW_IMAGE}|g" "${MANIFEST_PATH}"

              GIT_DIR_TARGET="${WORKSPACE}"
              if [ ! -d "${WORKSPACE}/.git" ]; then
                GIT_DIR_TARGET="${WORKSPACE}/.git-push-tmp"
                rm -rf "${GIT_DIR_TARGET}"
                git clone --depth 1 -b "${GIT_BRANCH_NAME}" \
                  "https://${GH_USER}:${GH_TOKEN}@github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git" \
                  "${GIT_DIR_TARGET}"
                mkdir -p "$(dirname "${GIT_DIR_TARGET}/${MANIFEST_PATH}")"
                cp "${MANIFEST_PATH}" "${GIT_DIR_TARGET}/${MANIFEST_PATH}"
              fi

              git -C "${GIT_DIR_TARGET}" config user.name "Jenkins CI"
              git -C "${GIT_DIR_TARGET}" config user.email "jenkins-ci@local.invalid"

              if git -C "${GIT_DIR_TARGET}" diff --quiet -- "${MANIFEST_PATH}"; then
                echo "Manifest already at ${NEW_IMAGE}; skipping commit."
                exit 0
              fi

              git -C "${GIT_DIR_TARGET}" add "${MANIFEST_PATH}"
              git -C "${GIT_DIR_TARGET}" commit -m "chore(gitops): promote ${IMAGE_NAME} to ${TAG}"

              AUTH_URL="https://${GH_USER}:${GH_TOKEN}@github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git"
              git -C "${GIT_DIR_TARGET}" push "${AUTH_URL}" "HEAD:${GIT_BRANCH_NAME}"
            '''
          }
        }
      }
      post {
        always {
          container('maven') {
            sh 'rm -rf "${WORKSPACE}/.git-push-tmp" || true'
          }
        }
      }
    }
  }
}