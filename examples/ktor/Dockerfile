# The server that `./gradlew installServer` puts in build/server. The image only copies it: the Lithe modules come from the local Maven repository until
# their release, which a build inside the image wouldn't have.
FROM eclipse-temurin:25-jre
COPY build/server /server
ENV PORT=8080
EXPOSE 8080
CMD ["java", "-cp", "/server/*", "demo.ServerKt"]
