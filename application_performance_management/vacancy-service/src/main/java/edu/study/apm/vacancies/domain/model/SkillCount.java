package edu.study.apm.vacancies.domain.model;

import java.io.Serializable;

public record SkillCount(
        String skill,
        long count
) implements Serializable {}
