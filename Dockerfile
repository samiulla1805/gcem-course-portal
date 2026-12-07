FROM eclipse-temurin:21-jdk-alpine

WORKDIR /app

# Install gcc + libc headers to compile the Native C Engine
RUN apk add --no-cache gcc musl-dev

COPY c ./c
COPY java/src ./java/src
COPY web ./web

# Compile Native C Engine (Linux binary) and Java Backend
RUN gcc -O2 -Wall -Wextra -o c/enrollment_engine c/enrollment_engine.c && \
    mkdir -p java/out data && \
    javac -encoding UTF-8 -d java/out $(find java/src -name "*.java")

ENV PORT=10000
EXPOSE 10000

CMD ["java", "-cp", "java/out", "com.enroll.Main"]
