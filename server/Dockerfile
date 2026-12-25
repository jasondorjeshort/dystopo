# Dystopo server image (T52; T58 added the build stage and tilebuild). Build from the repository root:
#
#   docker build -f server/Dockerfile -t dystopo-server .
#   docker run -p 8080:8080 -v dystopo-cache:/data/cache -v dystopo-out:/data/out dystopo-server
#
# The build stage fetches the libraries in a layer of its own, then compiles the server and tilebuild distributions
# with the Gradle wrapper (server/Dockerfile.dockerignore keeps cache/, out/ and build outputs out of the context).
# The last stage is the runtime: eclipse-temurin (EPL-2.0/
# GPL-2.0 with classpath exception JRE on Ubuntu) plus the DejaVu fonts (free license) so headless AWT can
# draw the sprite sheet's marker letters, the server under /opt/dystopo and tilebuild under /opt/tilebuild.
# The server runs tilebuild as a subprocess for profile=outdoors builds (DYSTOPO_TILEBUILD_HOME); tilebuild
# carries LGPL build tooling (GeoTools), shipped unmodified as separate jars and never on the server's classpath.
# docs/SERVER.md: config keys, the token, TLS behind a reverse proxy.
# T605: the files that decide which plugins and libraries Gradle resolves, picked out of the context by name, so a
# new module's build script or a new file under buildSrc is taken without a change here. The build stage copies the
# result, and BuildKit keys that copy by its contents: a change to any other file keeps the libraries' layer.
FROM eclipse-temurin:21-jdk AS buildfiles
RUN --mount=type=bind,target=/context \
    mkdir /buildfiles && cd /context \
    && find . -type f \( -name '*.gradle.kts' -o -name '*.gradle' -o -name gradle.properties -o -name '*.versions.toml' \
         -o -path './buildSrc/*' \) -exec cp --parents -t /buildfiles {} +

FROM eclipse-temurin:21-jdk AS build

WORKDIR /src
# T92: the Gradle distribution first, in a layer of its own keyed by the wrapper files only, so a cached
# build (CI keeps BuildKit layers in the Actions cache) never downloads it again, and a fresh one retries a
# transient error from GitHub's distribution host (a 500 failed CI run 38462712750 on 2026-10-13).
COPY gradlew ./
COPY gradle/wrapper gradle/wrapper
RUN chmod +x gradlew \
    && for i in 1 2 3 4 5; do \
         ./gradlew --no-daemon --version > /dev/null && exit 0; \
         echo "Gradle distribution download failed (try $i of 5), retrying"; sleep $((i * 15)); \
       done; \
    exit 1
# T605: every plugin and library of the two distributions, fetched before the sources are copied. Maven Central answers
# "429 Too Many Requests" at times, so a few spaced tries; a try keeps what the one before it fetched. The task
# resolves all of a module's configurations but the tests' (compile, runtime, the Kotlin compiler's and its plugins'
# own). The modules are the two distributions and the ones they depend on.
COPY <<"EOF" /tmp/fetch-libraries.init.gradle
allprojects {
    tasks.register("fetchLibraries") {
        doLast {
            def wanted = configurations.findAll { it.canBeResolved && !it.name.toLowerCase().contains("test") }
            wanted.each { configuration ->
                configuration.incoming.artifactView {
                    componentFilter { !(it instanceof org.gradle.api.artifacts.component.ProjectComponentIdentifier) }
                }.files.files
            }
            println "${project.path}: ${wanted.size()} configurations resolved"
        }
    }
}
EOF
COPY --from=buildfiles /buildfiles ./
# No Android SDK in this stage, so settings.gradle.kts leaves the app module out.
RUN for i in 1 2 3 4; do \
         ./gradlew --no-daemon --console=plain --init-script /tmp/fetch-libraries.init.gradle \
           :shared:fetchLibraries :serverlib:fetchLibraries :server:fetchLibraries :tilebuild:fetchLibraries \
           && echo "library files in the Gradle cache: $(find /root/.gradle/caches/modules-2/files-2.1 -type f | wc -l)" \
           && exit 0; \
         [ $i = 4 ] || { echo "fetching the libraries failed (try $i of 4), retrying"; sleep $((i * 30)); }; \
       done; \
    exit 1
COPY . .
# --offline: the layer above holds everything, and a library it lacks fails the build here instead of being fetched.
RUN chmod +x gradlew \
    && ./gradlew --no-daemon --offline --console=plain :server:installDist :tilebuild:installDist \
    && test -x server/build/install/server/bin/server \
    && ls tilebuild/build/install/tilebuild/lib/tilebuild*.jar \
    && echo "library files in the Gradle cache: $(find /root/.gradle/caches/modules-2/files-2.1 -type f | wc -l)"

FROM eclipse-temurin:21-jre

RUN apt-get update \
    && apt-get install -y --no-install-recommends fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --home-dir /data --shell /usr/sbin/nologin dystopo \
    && mkdir -p /data/cache /data/out \
    && chown -R dystopo /data

COPY --from=build /src/server/build/install/server /opt/dystopo
COPY --from=build /src/tilebuild/build/install/tilebuild /opt/tilebuild

# Relative paths in the config (the defaults "cache" and "out") resolve against /data. A config file
# mounted at /opt/dystopo/config/server.json is read without arguments; DYSTOPO_SERVER_TOKEN sets the
# bearer token without putting it in a file. Outdoors builds download Planetiler's aux data (about
# 1.45 GB, once) into the cache volume; DYSTOPO_TILEBUILD_HEAP is the subprocess heap (default 3g).
WORKDIR /data
USER dystopo
VOLUME ["/data/cache", "/data/out"]
EXPOSE 8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60" \
    DYSTOPO_TILEBUILD_HOME=/opt/tilebuild

# Exec form: the start script execs java, so java is PID 1 and gets SIGTERM (graceful shutdown).
ENTRYPOINT ["/opt/dystopo/bin/server"]
