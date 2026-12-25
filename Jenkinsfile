@Library('jenkins-k8s-shared-lib@main') _

pipeline {
  agent { label 'k8s-devsecops' }

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(daysToKeepStr: '14', numToKeepStr: '5', artifactNumToKeepStr: '3'))
  }

  environment {
    IMAGE_NAME         = 'uma-devsecops-demo'
    DOCKER_NAMESPACE   = 'umasankar33'
    DOCKER_REGISTRY    = 'docker.io'
    MANIFEST_PATH      = 'k8s/uma-devsecops-demo.yaml'
    GIT_REPO_URL       = 'https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git'
    GIT_BRANCH_NAME    = 'Dev'
    SONAR_HOST_URL     = 'http://sonarqube-sonarqube.sonarqube.svc.cluster.local:9000'
    SONAR_PROJECT_KEY  = 'uma-devsecops-demo'
    SONAR_PROJECT_NAME = 'UMA DevSecOps Demo'
    DOCKER_CREDS_ID    = 'DOCKERHUB_CREDS'
    GITHUB_CREDS_ID    = 'github-pat'
    SONAR_CREDS_ID     = 'sonarqube-token'
    MAVEN_OPTS         = '-Dmaven.repo.local=/cache/m2 -Djava.io.tmpdir=/tmp-work'
    TRIVY_CACHE        = '/cache/trivy'
    TMPDIR             = '/tmp-work'
  }

  stages {
    stage('Maven Build & Test') {
      steps {
        runMavenVerify(
          mavenRepo: '/cache/m2',
          tmpWork: env.TMPDIR,
          goals: 'clean verify'
        )
      }
    }

    stage('SonarQube Analysis') {
      steps {
        runSonarAnalysis(
          credentialsId: env.SONAR_CREDS_ID,
          hostUrl: env.SONAR_HOST_URL,
          projectKey: env.SONAR_PROJECT_KEY,
          projectName: env.SONAR_PROJECT_NAME,
          mavenRepo: '/cache/m2',
          tmpWork: env.TMPDIR
        )
      }
    }

    stage('Trivy FS Scan') {
      steps {
        runTrivyScan(
          mode: 'fs',
          cacheDir: env.TRIVY_CACHE,
          tmpWork: env.TMPDIR,
          targetPath: '.'
        )
      }
    }

    stage('BuildKit Build (Local Tar)') {
      steps {
        buildAndPushBuildkit(
          phase: 'build',
          credentialsId: env.DOCKER_CREDS_ID,
          registry: env.DOCKER_REGISTRY,
          namespace: env.DOCKER_NAMESPACE,
          imageName: env.IMAGE_NAME,
          tag: env.BUILD_NUMBER
        )
      }
    }

    stage('Trivy Image Scan (Gate)') {
      steps {
        runTrivyScan(
          mode: 'image',
          cacheDir: env.TRIVY_CACHE,
          artifactName: env.IMAGE_NAME,
          tag: env.BUILD_NUMBER
        )
      }
    }

    stage('Push Image to Docker Hub') {
      steps {
        buildAndPushBuildkit(
          phase: 'push',
          credentialsId: env.DOCKER_CREDS_ID,
          registry: env.DOCKER_REGISTRY,
          namespace: env.DOCKER_NAMESPACE,
          imageName: env.IMAGE_NAME,
          tag: env.BUILD_NUMBER
        )
      }
    }

    stage('Update Manifest Tag (GitOps)') {
      steps {
        updateGitopsManifest(
          credentialsId: env.GITHUB_CREDS_ID,
          repoUrl: env.GIT_REPO_URL,
          branch: env.GIT_BRANCH_NAME,
          manifestPath: env.MANIFEST_PATH,
          registry: env.DOCKER_REGISTRY,
          namespace: env.DOCKER_NAMESPACE,
          imageName: env.IMAGE_NAME,
          tag: env.BUILD_NUMBER
        )
      }
    }
  }
}