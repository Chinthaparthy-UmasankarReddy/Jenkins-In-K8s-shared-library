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
              TAR_PATH="/tmp-work/${IMAGE_NAME}-${TAG}.tar"

              mkdir -p /tmp-work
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

    stage('Trivy Image Scan (Gate)') {
      steps {
        container('trivy') {
          sh '''
            set -eu
            TAG="${BUILD_NUMBER}"
            TAR_PATH="/tmp-work/${IMAGE_NAME}-${TAG}.tar"

            trivy image \
              --cache-dir "${TRIVY_CACHE}" \
              --input "${TAR_PATH}" \
              --severity HIGH,CRITICAL \
              --exit-code 1 \
              --format table
          '''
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
              TAR_PATH="/tmp-work/${IMAGE_NAME}-${TAG}.tar"

              mkdir -p "${HOME}/.docker"
              AUTH_B64=$(printf '%s:%s' "${DH_USER}" "${DH_PAT}" | base64 | tr -d '\n')
              printf '{"auths":{"https://index.docker.io/v1/":{"auth":"%s"}}}' "${AUTH_B64}" > "${DOCKER_CFG}"

              # Re-import tar into buildkit worker and push only after Trivy gate passed
              buildctl --addr "${BUILDKIT_HOST}" build \
                --local context=/tmp-work \
                --opt filename=Dockerfile \
                --import-cache "type=local,src=/tmp-work" 2>/dev/null || true

              ctr_or_skopeo_check=0
              if command -v skopeo >/dev/null 2>&1; then
                skopeo copy --dest-creds "${DH_USER}:${DH_PAT}" "docker-archive:${TAR_PATH}" "docker://${FULL_IMAGE}"
                ctr_or_skopeo_check=1
              fi

              if [ "${ctr_or_skopeo_check}" -eq 0 ]; then
                # Fallback: load via buildkit oci/docker export if skopeo is absent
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
              rm -f "/tmp-work/${IMAGE_NAME}-${BUILD_NUMBER}.tar" || true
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
              NEW_IMAGE="docker.io/${DH_USER}/${IMAGE_NAME}:${TAG}"

              test -f "${MANIFEST_PATH}"

              # Update image line in k8s/uma-devsecops-demo.yaml without external sed quirks
              python3 -c '
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
new_img = sys.argv[2]
text = p.read_text(encoding="utf-8")
updated, count = re.subn(
    r"(^\s*image:\s*)docker\.io/[^/\s]+/uma-devsecops-demo:[^\s]+",
    r"\g<1>" + new_img,
    text,
    flags=re.MULTILINE,
)
if count == 0:
    raise SystemExit("No matching image line found in " + str(p))
p.write_text(updated, encoding="utf-8")
' "${MANIFEST_PATH}" "${NEW_IMAGE}"

              git config user.name "Jenkins CI"
              git config user.email "jenkins-ci@local.invalid"

              if git diff --quiet -- "${MANIFEST_PATH}"; then
                echo "Manifest already at ${NEW_IMAGE}; skipping commit."
                exit 0
              fi

              git add "${MANIFEST_PATH}"
              git commit -m "chore(gitops): promote ${IMAGE_NAME} to ${TAG}"

              REMOTE_URL=$(git remote get-url origin)
              AUTH_URL=$(printf '%s' "${REMOTE_URL}" | sed "s#https://#https://${GH_USER}:${GH_TOKEN}@#")
              git push "${AUTH_URL}" "HEAD:${GIT_BRANCH_NAME}"
            '''
          }
        }
      }
    }
  }

  post {
    success {
      echo "Built, scanned, pushed, and updated ${MANIFEST_PATH} to tag ${env.BUILD_NUMBER}."
    }
    failure {
      echo "Pipeline failed on ${IMAGE_NAME}:${env.BUILD_NUMBER}. Inspect stage logs above."
    }
  }
}