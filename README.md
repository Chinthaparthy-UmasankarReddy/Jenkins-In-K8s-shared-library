# Jenkins-In-K8s-shared-library
# UMA DevSecOps Demo — Kubernetes Jenkins CI/CD & GitOps Pipeline

End-to-end DevSecOps CI/CD and GitOps reference implementation for **UMA DevSecOps Demo** (`com.uma:uma-devsecops-demo`), running on a Kubernetes-backed Jenkins agent pod (`k8s-devsecops`), building with rootless BuildKit, gating on Trivy filesystem and container image scans, pushing to Docker Hub, updating the Kubernetes manifest tag back to Git, and deploying a hardened non-root workload on port `8080`.

---

## Architecture Overview

```text
Git Push (Dev branch)
  │
  ▼
Jenkins Controller (k8s-devsecops pod template: jnlp, maven, trivy, buildkit)
  ├── 1. Maven Build & Test     ──► mvn -B -ntp clean verify (JUnit, JaCoCo, Shade JAR)
  ├── 2. Trivy FS Scan          ──► vuln, secret, misconfig (HIGH/CRITICAL, --exit-code 1)
  ├── 3. BuildKit Build (Tar)   ──► moby/buildkit:rootless -> $WORKSPACE/.buildkit-tmp/*.tar
  ├── 4. Trivy Image Scan Gate  ──► scans local tar archive (HIGH/CRITICAL, --exit-code 1)
  ├── 5. Push Image             ──► docker.io/<user>/uma-devsecops-demo:<BUILD_NUMBER>
  └── 6. GitOps Manifest Update ──► updates k8s/uma-devsecops-demo.yaml & pushes HEAD:Dev
                                        │
                                        ▼
                            Kubernetes (uma-devsecops ns)
                        Deployment + Service (port 8080, non-root)

```

---

## Repository Structure

```text
.
├── Jenkinsfile
├── Dockerfile
├── pom.xml
├── k8s/
│   └── uma-devsecops-demo.yaml
└── README.md

```

---

## Prerequisites

* **Kubernetes cluster** with:
* A `build-agents` namespace (or your agent pod namespace) and ServiceAccount (`jenkins-controller` or equivalent RBAC allowing pod creation/deletion).
* A `uma-devsecops` namespace (created automatically by the manifest below).
* Jenkins controller reachable over WebSocket (`JENKINS_WEB_SOCKET=true`).


* **Docker Hub account** (e.g., `umasankar33`) and a Personal Access Token (PAT) with Read/Write scope.
* **GitHub repository** (`[https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git](https://github.com/Chinthaparthy-UmasankarReddy/Jenkins-In-K8s-shared-library.git)`, branch `Dev`) and a PAT with `Contents: Read and write` permissions.
* **Container images used in the pod template:**
* `jenkins/inbound-agent:latest-jdk21` (`jnlp`)
* `maven:3.9-eclipse-temurin-21` (`maven`)
* `aquasec/trivy:latest` (`trivy`)
* `moby/buildkit:rootless` (`buildkit`, with `seccompProfile: Unconfined` and `BUILDKITD_FLAGS=--oci-worker-no-process-sandbox`)



---

## Step-by-Step Setup

### Step 1: Create Jenkins Credentials

Create both credentials in **Manage Jenkins → Credentials → System → Global credentials (unrestricted) → Add Credentials** (or in the exact Jenkins Folder that contains your pipeline job):

1. **Docker Hub PAT**
* **Kind:** Username with password
* **ID:** `dockerhub-pat`
* **Username:** `<your-dockerhub-username>` (e.g., `umasankar33`)
* **Password:** `<dockerhub-pat>`


2. **GitHub PAT**
* **Kind:** Username with password
* **ID:** `github-pat`
* **Username:** `<your-github-username>`
* **Password:** `<github-pat>`



> Do **not** hardcode `DOCKERHUB_CREDS`, `DOCKERHUB_USER`, or `FULL_IMAGE` in `Jenkinsfile`. Bind `dockerhub-pat` inside `withCredentials` at runtime.

### Step 2: Configure the `k8s-devsecops` Pod Template

Ensure your Kubernetes cloud / JCasC pod template provisions `java-devsecops-local-*` with label `k8s-devsecops` and mounts `/home/jenkins/agent` (`workspace`) across `jnlp`, `maven`, `trivy`, and `buildkit`. Keep `tmp-work`, `maven-cache`, and `trivy-cache` as `emptyDir` volumes on the containers that use them.

### Step 3: Add `Dockerfile`

Multi-stage / non-root runtime image targeting Java 21 on port `8080`:

```dockerfile
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn -B -ntp -DskipTests dependency:go-offline
COPY src ./src
RUN mvn -B -ntp clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
ARG BUILD_NUMBER=dev
LABEL org.opencontainers.image.revision="${BUILD_NUMBER}"
RUN apk update && apk upgrade --no-cache \
    && addgroup -S appgroup && adduser -S appuser -G appgroup
WORKDIR /app
COPY --chown=appuser:appgroup --from=build /workspace/target/uma-devsecops-demo-1.0.0-SNAPSHOT.jar app.jar
USER appuser
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS:-} -jar /app/app.jar"]

```

### Step 4: Add Kubernetes Manifests (`k8s/uma-devsecops-demo.yaml`)

```yaml
apiVersion: v1
kind: Namespace
metadata:
  name: uma-devsecops
  labels:
    app.kubernetes.io/name: uma-devsecops-demo
    app.kubernetes.io/part-of: devsecops-pipeline
---
apiVersion: apps/v1
kind: Deployment
metadata:
  name: uma-devsecops-demo
  namespace: uma-devsecops
  labels:
    app: uma-devsecops-demo
    app.kubernetes.io/name: uma-devsecops-demo
    app.kubernetes.io/version: "10"
spec:
  replicas: 2
  revisionHistoryLimit: 5
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxSurge: 1
      maxUnavailable: 0
  selector:
    matchLabels:
      app: uma-devsecops-demo
  template:
    metadata:
      labels:
        app: uma-devsecops-demo
        app.kubernetes.io/version: "10"
    spec:
      automountServiceAccountToken: false
      securityContext:
        runAsNonRoot: true
        seccompProfile:
          type: RuntimeDefault
      containers:
        - name: app
          image: docker.io/umasankar33/uma-devsecops-demo:10
          imagePullPolicy: IfNotPresent
          ports:
            - name: http
              containerPort: 8080
              protocol: TCP
          env:
            - name: JAVA_OPTS
              value: "-XX:MaxRAMPercentage=75.0 -Djava.io.tmpdir=/tmp"
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            capabilities:
              drop:
                - ALL
          resources:
            requests:
              cpu: "100m"
              memory: "256Mi"
            limits:
              cpu: "500m"
              memory: "512Mi"
          volumeMounts:
            - name: tmp
              mountPath: /tmp
          startupProbe:
            tcpSocket:
              port: http
            initialDelaySeconds: 5
            periodSeconds: 5
            failureThreshold: 12
          readinessProbe:
            tcpSocket:
              port: http
            initialDelaySeconds: 10
            periodSeconds: 10
            failureThreshold: 3
          livenessProbe:
            tcpSocket:
              port: http
            initialDelaySeconds: 20
            periodSeconds: 15
            failureThreshold: 3
      volumes:
        - name: tmp
          emptyDir:
            sizeLimit: 256Mi
---
apiVersion: v1
kind: Service
metadata:
  name: uma-devsecops-demo
  namespace: uma-devsecops
  labels:
    app: uma-devsecops-demo
spec:
  type: ClusterIP
  selector:
    app: uma-devsecops-demo
  ports:
    - name: http
      port: 8080
      targetPort: http
      protocol: TCP

```

### Step 5: Add `Jenkinsfile`

```groovy
pipeline {
  agent {
    label 'k8s-devsecops'
  }

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(
      daysToKeepStr: '14',
      numToKeepStr: '5',
      artifactNumToKeepStr: '3'
    ))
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
            credentialsId: 'dockerhub-pat',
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

    stage('Trivy Image Scan (Gate)') {
      steps {
        container('trivy') {
          sh '''
            set -eu
            TAG="${BUILD_NUMBER}"
            TAR_PATH="${WORKSPACE}/.buildkit-tmp/${IMAGE_NAME}-${TAG}.tar"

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
            credentialsId: 'dockerhub-pat',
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

  post {
    success {
      echo "Built, scanned, pushed, and updated ${MANIFEST_PATH} to tag ${env.BUILD_NUMBER}."
    }
    failure {
      echo "Pipeline failed on ${IMAGE_NAME}:${env.BUILD_NUMBER}. Inspect stage logs above."
    }
  }
}

```

### Step 6: Deploy & Verify on Kubernetes

```bash
kubectl apply -f k8s/uma-devsecops-demo.yaml
kubectl rollout status deployment/uma-devsecops-demo -n uma-devsecops --timeout=120s
kubectl get pods,svc,endpoints -n uma-devsecops -o wide

```

Optional port-forward smoke check:

```bash
kubectl port-forward svc/uma-devsecops-demo -n uma-devsecops 18080:8080

```

### Step 7: Discard Old Jenkins Builds

1. Set `buildDiscarder(logRotator(...))` in `Jenkinsfile` options (already configured above to keep `5` builds / `3` artifact sets / `14` days).
2. To purge old builds immediately, open **Manage Jenkins → Script Console** and run:

```groovy
def job = Jenkins.instance.getItemByFullName('uma-devsecops-demo')
def keep = 5

if (job != null) {
  def builds = job.builds.toList()
  builds.drop(keep).each { build ->
    println "Deleting ${build}"
    build.delete()
  }
} else {
  println "Job not found"
}

```

---

## Troubleshooting Reference

| Symptom | Root Cause | Fix |
| --- | --- | --- |
| `Could not find credentials entry with ID 'null'` | `credentialsId` referenced an unset `DOCKERHUB_CREDS` env var | Use literal `'dockerhub-pat'` in `withCredentials` |
| `syntax error: bad substitution` in `sh` | POSIX `sh`/`dash` expansion quirk on `${BUILD_NUMBER}` | Assign `TAG="${BUILD_NUMBER}"` and construct `FULL_IMAGE` inside the stage |
| `mkdir: can't create directory '/tmp-work': Permission denied` | `buildkit` container lacks `/tmp-work` volume mount | Store tar archives under `${WORKSPACE}/.buildkit-tmp` and remove stray `mkdir -p /tmp-work` |
| `fatal: not in a git directory` during push | Workspace `.git` missing, detached, or overridden by `GIT_DIR` | Unset `GIT_DIR`/`GIT_WORK_TREE`, clone `Dev` into `${WORKSPACE}/.git-push-tmp`, and run `git -C` |
| Groovy `unexpected char: '\'` | Inline regex inside Groovy-parsed string | Use `sed -i -E` inside single-quoted `sh '''...'''` (no `python3 - <<'PYEOF'` in `maven` image) |


That Groovy snippet goes in Jenkins's **Script Console** (in the web UI, not inside your `Jenkinsfile` or Git repo).

### Exact Menu Path

1. Open **Manage Jenkins** (from the left sidebar).
2. Click **Script Console**.
3. Paste the Groovy snippet into the text box.
4. Click **Run**.

### Quick Checks Before Running

* **Folder path:** If `uma-devsecops-demo` lives inside a Jenkins folder (for example, `devsecops/uma-devsecops-demo`), pass the full path to `getItemByFullName(...)`.
* **Dry run first:** Comment out `build.delete()` on your first run so you can verify which build numbers will be removed before deleting them.

To discard old builds in your `uma-devsecops-demo` pipeline, tighten `buildDiscarder` in your `Jenkinsfile` (and, if you want to purge already-stored history right now, run a one-time Groovy script on the controller).

### 1. Update `Jenkinsfile` (`options`)

You already have `buildDiscarder(logRotator(numToKeepStr: '15'))`. Lowering `numToKeepStr` (and optionally adding `artifactNumToKeepStr` / `daysToKeepStr`) keeps build metadata and archived JaCoCo/Surefire XMLs from bloating controller PVC storage:

```groovy
  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(
      daysToKeepStr: '14',
      numToKeepStr: '5',
      artifactNumToKeepStr: '3'
    ))
  }

```

### 2. Purge Existing Builds Immediately (One-Time Controller Cleanup)

`buildDiscarder` mostly applies on future runs (or when a job's retention rules are saved/reloaded). To wipe old builds on `uma-devsecops-demo` right away, run this in **Manage Jenkins → Script Console** (adjust `keep = 5`):

```groovy
def job = Jenkins.instance.getItemByFullName('uma-devsecops-demo')
def keep = 5

if (job != null) {
  def builds = job.builds.toList()
  builds.drop(keep).each { build ->
    println "Deleting ${build}"
    build.delete()
  }
} else {
  println "Job not found"
}

```

### 3. Verify

* Commit and push the `Jenkinsfile` change to `Dev`, then run one build so Jenkins applies the new `logRotator` limits.
* Check the job's **Build History** sidebar and confirm only the newest `5` builds remain (and check `du -sh` on your Jenkins controller's `jobs/uma-devsecops-demo` PVC if disk space was tight).