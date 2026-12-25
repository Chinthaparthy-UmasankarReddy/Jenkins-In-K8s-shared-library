# Jenkins Kubernetes DevSecOps Shared Library — Implementation & Multi-Project User Guide

Step-by-step guide to structuring, publishing, wiring in the **Jenkins UI**, and consuming the parameterized `jenkins-k8s-shared-library` across Java 21 / Maven applications running on Kubernetes (`jenkins-ci`, `sonarqube`, and `uma-devsecops` namespaces).

---

## 1. Repository Structure

Keep all library code in lowercase directories (`vars/`, `resources/`) and avoid storing app-specific GitOps manifests inside the shared library repo once production promotion starts:

```text
Jenkins-In-K8s-shared-library/
├── README.md
├── vars/
│   ├── runMavenVerify.groovy          # Maven build, test & surefire/failsafe archive
│   ├── runSonarAnalysis.groovy        # SonarQube analysis via maven-plugin coordinates
│   ├── runTrivyScan.groovy            # Filesystem (fs) or tar image security gate
│   ├── buildAndPushBuildkit.groovy    # Rootless BuildKit tar build + Docker Hub push
│   ├── updateGitopsManifest.groovy    # Isolated .git-push-tmp manifest tag update
│   └── devsecopsPipeline.groovy       # Optional full-pipeline wrapper
└── resources/                         # Only for shared templates/defaults (optional)

```

---

## 2. Step-by-Step Shared Library Implementation

### Step 2.1: Create the Parameterized `vars/*.groovy` Files

Every `vars/*.groovy` step accepts a `Map cfg = [:]` and validates required keys up front so multi-project callers never silently fall back to another application's name, namespace, or SonarQube key.

* **`vars/runMavenVerify.groovy`** — Executes `mvn -B -ntp` with isolated `/cache/m2` and `/tmp-work`, archiving XML test reports in `finally`.
* **`vars/runSonarAnalysis.groovy`** — Runs `org.sonarsource.scanner.maven:sonar-maven-plugin:5.0.0.4389:sonar` against `cfg.hostUrl` (e.g., `[http://sonarqube-sonarqube.sonarqube.svc.cluster.local:9000](http://sonarqube-sonarqube.sonarqube.svc.cluster.local:9000)`) using `cfg.credentialsId` (`sonarqube-token`).
* **`vars/runTrivyScan.groovy`** — Supports `mode: 'fs'` (scans `cfg.targetPath`) and `mode: 'image'` (scans `${WORKSPACE}/.buildkit-tmp/${artifactName}-${tag}.tar`).
* **`vars/buildAndPushBuildkit.groovy`** — Supports `phase: 'build'`, `'push'`, or `'both'` against rootless BuildKit (`unix:///run/user/1000/buildkit/buildkitd.sock`), writing temporary Docker config only during push and cleaning up in `finally`.
* **`vars/updateGitopsManifest.groovy`** — Updates `image:` via `sed -i -E`, clones `cfg.repoUrl` (`cfg.branch`) into `${WORKSPACE}/.git-push-tmp` with `GIT_DIR`/`GIT_WORK_TREE` unset, skips empty diffs, commits, pushes, and removes `.git-push-tmp` in `finally`.
* **`vars/devsecopsPipeline.groovy`** — Optional declarative wrapper for standard services; for custom pre/post hooks or non-Maven steps, call the individual `vars/*.groovy` steps from each project's `Jenkinsfile`.

### Step 2.2: Pin Releases with Tags (Recommended)

Commit your library to `main` (or `Dev` during testing) and tag releases (`v1.0.0`, `v1.1.0`). Consumer pipelines should pin `@v1.0.0` or `@main` rather than leaving versions implicit.

---

## 3. Jenkins UI Wiring Setup

### Step 3.1: Add Required Credentials

1. Open **Manage Jenkins → Credentials → System → Global credentials (unrestricted) → Add Credentials**.
2. Create the credentials referenced by your pipelines:
* **`sonarqube-token`** (*Secret text*) — SonarQube project/user analysis token.
* **`github-pat`** (*Username with password*) — GitHub username + PAT with read/write access to the target GitOps manifest repo.
* **`dockerhub-pat`** (*Username with password*) — Docker Hub username + access token for image pushes.



### Step 3.2: Register the Global Pipeline Library

1. Open **Manage Jenkins → System → Global Pipeline Libraries → Add**.
2. Configure:
* **Name:** `jenkins-k8s-shared-lib` (must match `@Library('jenkins-k8s-shared-lib@...') _`).
* **Default version:** `main` (or your default branch).
* **Load implicitly:** Unchecked (explicit `@Library` makes dependencies clear per repo).
* **Retrieval method:** **Modern SCM → Git**.
* **Project Repository:** `[https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git](https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git)`.
* **Credentials:** Select `github-pat` if the library repo is private; leave blank for public repos.


3. Click **Save**.

### Step 3.3: Verify Agent Pod & Controller Health

Before running jobs, verify your Kubernetes cloud agent label (`k8s-devsecops`) has `maven`, `trivy`, and `buildkit` containers, and confirm the controller is healthy:

```bash
kubectl get pods -n jenkins-ci
kubectl logs jenkins-0 -n jenkins-ci -c jenkins --tail=50

```

---

## 4. User Guide for Other Projects

### Option A: Standard Stage-by-Stage `Jenkinsfile` (Recommended for Flexibility)

Use this pattern in any Java 21 / Maven repository (such as `uma-devsecops-demo`):

```groovy
@Library('jenkins-k8s-shared-lib@main') _

pipeline {
  agent { label 'k8s-devsecops' }

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(daysToKeepStr: '14', numToKeepStr: '5', artifactNumToKeepStr: '3'))
  }

  environment {
    IMAGE_NAME         = 'uma-devsecops-demo'
    IMAGE_NAMESPACE    = 'umasankar33'
    MANIFEST_PATH      = 'k8s/uma-devsecops-demo.yaml'
    GIT_REPO_URL       = 'https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git'
    GIT_BRANCH_NAME    = 'Dev'
    SONAR_HOST_URL     = 'http://sonarqube-sonarqube.sonarqube.svc.cluster.local:9000'
    SONAR_PROJECT_KEY  = 'uma-devsecops-demo'
    SONAR_PROJECT_NAME = 'UMA DevSecOps Demo'
    DOCKER_CREDS_ID    = 'dockerhub-pat'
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
          tmpWork: '/tmp-work',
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
          tmpWork: '/tmp-work'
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
          namespace: env.IMAGE_NAMESPACE,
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
          namespace: env.IMAGE_NAMESPACE,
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
          namespace: env.IMAGE_NAMESPACE,
          imageName: env.IMAGE_NAME,
          tag: env.BUILD_NUMBER
        )
      }
    }
  }
}

```

### Option B: Thin Wrapper via `devsecopsPipeline`

```groovy
@Library('jenkins-k8s-shared-lib@v1.0.0') _

devsecopsPipeline(
  agentLabel: 'k8s-devsecops',
  imageName: 'orders-service',
  imageNamespace: 'umasankar33',
  manifestPath: 'k8s/orders-service.yaml',
  repoUrl: 'https://github.com/Chinthaparthy-UmasankarReddy/orders-gitops-manifests.git',
  branch: 'main',
  sonarHostUrl: 'http://sonarqube-sonarqube.sonarqube.svc.cluster.local:9000',
  sonarProjectKey: 'orders-service',
  sonarProjectName: 'Orders Service'
)

```

### Parameter Cheat Sheet

| Parameter | Required? | Purpose |
| --- | --- | --- |
| `imageName` | Yes | Container image repository name and tar filename prefix |
| `imageNamespace` / `namespace` | Recommended | Registry namespace/org (avoids falling back to Git/Docker username) |
| `manifestPath` | Yes (GitOps) | Relative path inside the app repo and target GitOps repo |
| `repoUrl` & `branch` | Yes (GitOps) | Target repository and branch receiving the image tag commit |
| `sonarHostUrl` & `sonarProjectKey` | Yes (Sonar) | In-cluster SonarQube URL and project key |
| `credentialsId` overrides | Optional | Use per-project credential IDs if isolating secrets by team |

---

## 5. Onboarding Checklist & Troubleshooting

1. **Manifest exists in the app repo:** Confirm `k8s/<app>.yaml` exists in the workspace and has a `docker.io/<ns>/<image>:<tag>` line before running `updateGitopsManifest`.
2. **Keep GitOps commits out of the library repo:** Point `GIT_REPO_URL` to a dedicated app/GitOps manifest repo once initial testing passes.
3. **Script Security approvals:** If Jenkins pauses on **In-process Script Approval**, review the `vars/*.groovy` call in **Manage Jenkins → In-process Script Approval** (prefer standard `Map.get`, `sh`, and `withCredentials` over reflection).
4. **SonarQube webhook note:** On local Kubernetes with webhook SSRF validation enabled, omit `waitForQualityGate` unless Jenkins is reachable via a non-loopback/allowed URL.