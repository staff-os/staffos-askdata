FROM eclipse-temurin:21-jre
WORKDIR /srv
COPY target/staffos-askdata.jar app.jar
USER 65534:65534
ENTRYPOINT ["java","-XX:MaxRAMPercentage=65","-jar","app.jar"]
