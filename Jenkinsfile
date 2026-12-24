pipeline {
  agent {
    label 'k8s-devsecops'
  }

  options {
    timestamps()
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '15'))
  }

  environment {
    IMAGE_NAME    = 'uma-devsecops-demo'
    REGISTRY_HOST = 'local-registry.jenkins-ci.svc.cluster.local:5000'
    IMAGE_TAG     = "${env.BUILD_NUMBER}"
    FULL_IMAGE    = "${REGISTRY_HOST}/${IMAGE_NAME}:${IMAGE_TAG}"
    MAVEN_OPTS    = '-Dmaven.repo.local=/cache/m2 -Djava.io.tmpdir=/tmp-work'
    TRIVY_CACHE   = '/cache/trivy'
    TMPDIR        = '/tmp-work'
  }

//   stages {
//     stage('Checkout') {
//       steps {
//         checkout scm
//       }
//     }

    stage('Maven Build & Test') {
      steps {
        container('maven') {
          sh '''
            set -euo pipefail
            mkdir -p /cache/m2 /tmp-work
            mvn -B -ntp clean verify
          '''
        }
      }
      post {
        always {
          junit allowEmptyResults: true, testResults: '**/target/surefire-reports/*.xml,**/target/failsafe-reports/*.xml'
        }
      }
    }

    stage('Trivy FS Scan') {
      steps {
        container('trivy') {
          sh '''
            set -euo pipefail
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
          sh '''
            set -euo pipefail
            export BUILDKIT_HOST="unix:///run/user/1000/buildkit/buildkitd.sock"

            # Wait briefly for rootless buildkitd socket on fresh pod startup
            for i in $(seq 1 15); do
              if buildctl --addr "${BUILDKIT_HOST}" debug workers >/dev/null 2>&1; then
                break
              fi
              sleep 1
            done

            buildctl --addr "${BUILDKIT_HOST}" build \
              --frontend dockerfile.v0 \
              --local context=. \
              --local dockerfile=. \
              --opt filename=Dockerfile \
              --opt build-arg:BUILD_NUMBER="${IMAGE_TAG}" \
              --output type=image,name="${FULL_IMAGE}",push=true,registry.insecure=true
          '''
        }
      }
    }

    stage('Trivy Image Scan') {
      steps {
        container('trivy') {
          sh '''
            set -euo pipefail
            trivy image \
              --cache-dir "${TRIVY_CACHE}" \
              --insecure \
              --severity HIGH,CRITICAL \
              --exit-code 0 \
              --format table \
              "${FULL_IMAGE}"
          '''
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