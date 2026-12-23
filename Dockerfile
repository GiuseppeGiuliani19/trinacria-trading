# Prima costruisce interfaccia e server, poi tiene solo ciò che serve per farli girare
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN sh ./mvnw -q -B -DskipTests package \
 && java -Djarmode=tools -jar target/trinacria-trading-*.jar extract --destination /app \
 && mv /app/trinacria-trading-*.jar /app/app.jar

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app .
# Poca memoria e poco processore: il piano gratuito ha 512 MB e un decimo di processore
ENV JDK_JAVA_OPTIONS="-XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:MaxRAMPercentage=50 -Xss512k -Xlog:cds=error,cds+dynamic=error"
# Un avvio di prova prepara le classi già lette: quelli veri durano meno della metà
RUN DB_URL="jdbc:h2:mem:prova;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH" \
    java -XX:ArchiveClassesAtExit=app.jsa -Dspring.context.exit=onRefresh -jar app.jar \
 && useradd --system trinacria && mkdir data && chown trinacria data
USER trinacria
CMD ["java", "-XX:SharedArchiveFile=app.jsa", "-jar", "app.jar"]
