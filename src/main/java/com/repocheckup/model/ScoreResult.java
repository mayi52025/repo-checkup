package com.repocheckup.model;

import java.util.List;

public record ScoreResult(int total, String grade, boolean veto, List<DimensionScore> dimensions) {
}
