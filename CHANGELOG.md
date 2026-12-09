# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Multi-module Maven build: `qlyro-bom`, `qlyro-core`, `qlyro-spring-boot-starter`,
  `qlyro-maven-plugin`, `qlyro-samples/bookstore`.
- CI on JDK 17, 21 and 25 against graphql-java 25.0 and 26.0, plus Spring Boot 4.1 and 4.2
  compatibility jobs.
- Release profile for Maven Central (sources, javadoc, GPG signatures, Central Portal).
