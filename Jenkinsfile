pipeline {
  agent {
    label 'k8s-devsecops'
  }

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(
      daysToKeepStr: '1',
      numToKeepStr: '5',
      artifactNumToKeepStr: '1'
    ))
  }

  environment {
    IMAGE_NAME       = 'uma-devsecops-demo'
    MANIFEST_PATH    = 'k8s/uma-devsecops-demo.yaml'
    GIT_REPO_URL     = 'https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git'
    GIT_BRANCH_NAME  = 'Dev'
    SONAR_HOST_URL   = 'http://sonarqube-sonarqube.sonarqube.svc.cluster.local:9000'
    SONAR_PROJECT_KEY= 'uma-devsecops-demo'
    MAVEN_OPTS       = '-Dmaven.repo.local=/cache/m2 -Djava.io.tmpdir=/tmp-work'
    TRIVY_CACHE      = '/cache/trivy'
    TMPDIR           = '/tmp-work'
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
    
    stage('SonarQube Analysis') {
      steps {
        container('maven') {
          withCredentials([
            string(credentialsId: 'sonarqube-token', variable: 'SONAR_TOKEN')
          ]) {
            sh '''
              set -eu
              mvn -B -ntp org.sonarsource.scanner.maven:sonar-maven-plugin:sonar \
                -Dsonar.host.url="${SONAR_HOST_URL}" \
                -Dsonar.token="${SONAR_TOKEN}" \
                -Dsonar.projectKey="${SONAR_PROJECT_KEY}" \
                -Dsonar.projectName="UMA DevSecOps Demo" \
                -Dsonar.branch.name="${GIT_BRANCH_NAME}" \
                -Dsonar.java.binaries=target/classes \
                -Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml
            '''
          }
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
              unset GIT_DIR GIT_WORK_TREE || true

              TAG="${BUILD_NUMBER}"
              DH_USER="umasankar33"
              NEW_IMAGE="docker.io/${DH_USER}/${IMAGE_NAME}:${TAG}"
              REPO_URL="https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git"
              AUTH_URL="https://${GH_USER}:${GH_TOKEN}@github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git"
              PUSH_DIR="${WORKSPACE}/.git-push-tmp"

              test -f "${WORKSPACE}/${MANIFEST_PATH}"
              grep -q "docker.io/.*/${IMAGE_NAME}:" "${WORKSPACE}/${MANIFEST_PATH}"
              sed -i -E "s|(^[[:space:]]*image:[[:space:]]*)docker\\.io/[^/[:space:]]+/${IMAGE_NAME}:[^[:space:]]+|\\1${NEW_IMAGE}|g" "${WORKSPACE}/${MANIFEST_PATH}"

              rm -rf "${PUSH_DIR}"
              git clone --depth 1 -b "${GIT_BRANCH_NAME}" "${AUTH_URL}" "${PUSH_DIR}"

              mkdir -p "$(dirname "${PUSH_DIR}/${MANIFEST_PATH}")"
              cp "${WORKSPACE}/${MANIFEST_PATH}" "${PUSH_DIR}/${MANIFEST_PATH}"

              git -C "${PUSH_DIR}" config user.name "Jenkins CI"
              git -C "${PUSH_DIR}" config user.email "jenkins-ci@local.invalid"

              if git -C "${PUSH_DIR}" diff --quiet -- "${MANIFEST_PATH}"; then
                echo "Manifest already at ${NEW_IMAGE}; skipping commit."
                exit 0
              fi

              git -C "${PUSH_DIR}" add "${MANIFEST_PATH}"
              git -C "${PUSH_DIR}" commit -m "chore(gitops): promote ${IMAGE_NAME} to ${TAG}"
              git -C "${PUSH_DIR}" push "${AUTH_URL}" "HEAD:${GIT_BRANCH_NAME}"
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