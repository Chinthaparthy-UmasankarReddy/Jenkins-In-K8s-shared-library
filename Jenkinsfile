pipeline {
  agent {
    label 'k8s-devsecops'
  }

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '15'))
  }

  environment {
    DOCKERHUB_CREDS = 'dockerhub-pat'
    DOCKERHUB_USER  = 'umasankar33'
    IMAGE_NAME      = 'uma-devsecops-demo'
    IMAGE_TAG       = "${env.BUILD_NUMBER}"
    FULL_IMAGE      = "docker.io/${DOCKERHUB_USER}/${IMAGE_NAME}:${IMAGE_TAG}"
    MAVEN_OPTS      = '-Dmaven.repo.local=/cache/m2 -Djava.io.tmpdir=/tmp-work'
    TRIVY_CACHE     = '/cache/trivy'
    TMPDIR          = '/tmp-work'
  }

  stages {
    stage('Checkout') {
      steps {
        checkout scm
      }
    }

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
              --exit-code 0 \
              --format table \
              .
          '''
        }
      }
    }

    stage('BuildKit Build & Push') {
      steps {
        container('buildkit') {
          withCredentials([usernamePassword(
            credentialsId: "${env.DOCKERHUB_CREDS}",
            usernameVariable: 'DH_USER',
            passwordVariable: 'DH_PAT'
          )]) {
            sh '''
              set -eu
              export BUILDKIT_HOST="unix:///run/user/1000/buildkit/buildkitd.sock"
              DOCKER_CFG="${HOME}/.docker/config.json"

              mkdir -p "${HOME}/.docker"
              AUTH_B64=$(printf '%s:%s' "${DH_USER}" "${DH_PAT}" | base64 | tr -d '\n')
              printf '{"auths":{"https://index.docker.io/v1/":{"auth":"%s"}}}' "${AUTH_B64}" > "${DOCKER_CFG}"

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
                --opt build-arg:BUILD_NUMBER="${IMAGE_TAG}" \
                --output type=image,name="docker.io/${DOCKERHUB_USER}/${IMAGE_NAME}:${IMAGE_TAG}",push=true
            '''
          }
        }
      }
      post {
        always {
          container('buildkit') {
            sh 'rm -f "${HOME}/.docker/config.json" || true'
          }
        }
      }
    }

    stage('Trivy Image Scan') {
      steps {
        container('trivy') {
          withCredentials([usernamePassword(
            credentialsId: "${env.DOCKERHUB_CREDS}",
            usernameVariable: 'DH_USER',
            passwordVariable: 'DH_PAT'
          )]) {
            sh '''
              set -eu
              export TRIVY_USERNAME="${DH_USER}"
              export TRIVY_PASSWORD="${DH_PAT}"
              trivy image \
                --cache-dir "${TRIVY_CACHE}" \
                --severity HIGH,CRITICAL \
                --exit-code 0 \
                --format table \
                "docker.io/${DOCKERHUB_USER}/${IMAGE_NAME}:${IMAGE_TAG}"
            '''
          }
        }
      }
    }
  }

  post {
    success {
      echo "Published ${FULL_IMAGE} cleanly."
    }
    failure {
      echo "Pipeline failed on ${FULL_IMAGE}. Inspect stage logs above."
    }
  }
}