def call(Map cfg = [:]) {
  String agentLabel      = cfg.get('agentLabel')
  String imageName       = cfg.get('imageName')
  String manifestPath    = cfg.get('manifestPath')
  String repoUrl         = cfg.get('repoUrl')
  String branch          = cfg.get('branch')
  String sonarHostUrl    = cfg.get('sonarHostUrl')
  String sonarProjectKey = cfg.get('sonarProjectKey', imageName)
  String sonarProjectName= cfg.get('sonarProjectName', imageName)
  String registry        = cfg.get('registry', 'docker.io')
  String imageNamespace  = cfg.get('imageNamespace', '')
  String gitNamespace    = cfg.get('gitNamespace', imageNamespace)
  String dockerCredsId   = cfg.get('dockerCredsId', 'dockerhub-pat')
  String githubCredsId   = cfg.get('githubCredsId', 'github-pat')
  String sonarCredsId    = cfg.get('sonarCredsId', 'sonarqube-token')
  String keepBuilds      = cfg.get('keepBuilds', '5')
  String keepArtifacts   = cfg.get('keepArtifacts', '3')
  String keepDays        = cfg.get('keepDays', '14')

  if (!agentLabel || !imageName || !manifestPath || !repoUrl || !branch || !sonarHostUrl) {
    error "devsecopsPipeline requires agentLabel, imageName, manifestPath, repoUrl, branch, and sonarHostUrl"
  }

  pipeline {
    agent { label agentLabel }

    options {
      disableConcurrentBuilds()
      buildDiscarder(logRotator(
        daysToKeepStr: keepDays,
        numToKeepStr: keepBuilds,
        artifactNumToKeepStr: keepArtifacts
      ))
    }

    stages {
      stage('Maven Build & Test') {
        steps {
          runMavenVerify(goals: cfg.get('mavenGoals', 'clean verify'))
        }
      }

      stage('SonarQube Analysis') {
        steps {
          runSonarAnalysis(
            credentialsId: sonarCredsId,
            hostUrl: sonarHostUrl,
            projectKey: sonarProjectKey,
            projectName: sonarProjectName
          )
        }
      }

      stage('Trivy FS Scan') {
        steps {
          runTrivyScan(mode: 'fs')
        }
      }

      stage('BuildKit Build (Local Tar)') {
        steps {
          buildAndPushBuildkit(
            phase: 'build',
            credentialsId: dockerCredsId,
            registry: registry,
            namespace: imageNamespace,
            imageName: imageName,
            tag: env.BUILD_NUMBER,
            dockerfile: cfg.get('dockerfile', 'Dockerfile')
          )
        }
      }

      stage('Trivy Image Scan (Gate)') {
        steps {
          runTrivyScan(
            mode: 'image',
            artifactName: imageName,
            tag: env.BUILD_NUMBER
          )
        }
      }

      stage('Push Image to Docker Hub') {
        steps {
          buildAndPushBuildkit(
            phase: 'push',
            credentialsId: dockerCredsId,
            registry: registry,
            namespace: imageNamespace,
            imageName: imageName,
            tag: env.BUILD_NUMBER,
            dockerfile: cfg.get('dockerfile', 'Dockerfile')
          )
        }
      }

      stage('Update Manifest Tag (GitOps)') {
        steps {
          updateGitopsManifest(
            credentialsId: githubCredsId,
            repoUrl: repoUrl,
            branch: branch,
            manifestPath: manifestPath,
            registry: registry,
            namespace: gitNamespace,
            imageName: imageName,
            tag: env.BUILD_NUMBER
          )
        }
      }
    }
  }
}