@Library('jenkins-k8s-shared-lib@main') _

pipeline {
  agent { label 'k8s-devsecops' }

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(daysToKeepStr: '14', numToKeepStr: '5', artifactNumToKeepStr: '3'))
  }

  environment {
    IMAGE_NAME        = 'uma-devsecops-demo'
    MANIFEST_PATH     = 'k8s/uma-devsecops-demo.yaml'
    GIT_REPO_URL      = 'https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git'
    GIT_BRANCH_NAME   = 'Dev'
    SONAR_HOST_URL    = 'http://sonarqube-sonarqube.sonarqube.svc.cluster.local:9000'
    SONAR_PROJECT_KEY = 'uma-devsecops-demo'
    MAVEN_OPTS        = '-Dmaven.repo.local=/cache/m2 -Djava.io.tmpdir=/tmp-work'
    TRIVY_CACHE       = '/cache/trivy'
    TMPDIR            = '/tmp-work'
  }

  stages {
    stage('Maven Build & Test') {
      steps {
        container('maven') {
          sh 'set -eu && mkdir -p /cache/m2 /tmp-work && mvn -B -ntp clean verify'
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
        runSonarAnalysis(
          projectKey: env.SONAR_PROJECT_KEY,
          projectName: 'UMA DevSecOps Demo',
          hostUrl: env.SONAR_HOST_URL
        )
      }
    }

    stage('Trivy FS Scan') {
      steps {
        container('trivy') {
          sh 'set -eu && mkdir -p "${TRIVY_CACHE}" /tmp-work && trivy fs --cache-dir "${TRIVY_CACHE}" --scanners vuln,secret,misconfig --severity HIGH,CRITICAL --exit-code 1 --format table .'
        }
      }
    }

    stage('Update Manifest Tag (GitOps)') {
      steps {
        updateGitopsManifest(
          repoUrl: env.GIT_REPO_URL,
          branch: env.GIT_BRANCH_NAME,
          manifestPath: env.MANIFEST_PATH,
          imageName: env.IMAGE_NAME,
          tag: env.BUILD_NUMBER
        )
      }
    }
  }
}