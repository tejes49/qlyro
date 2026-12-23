/**
 * The {@code qlyro} actuator endpoint (CLAUDE.md §9 Phase 6): configuration summary, lint findings,
 * estimate-versus-actual cost per coordinate, and the calibration advisor's suggestions. Active only
 * with Spring Boot Actuator, and not exposed over HTTP unless the application includes it in
 * {@code management.endpoints.web.exposure.include}.
 */
@NullMarked
package io.github.tejes49.qlyro.spring.actuator;

import org.jspecify.annotations.NullMarked;
