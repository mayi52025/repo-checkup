package com.repocheckup.service.rule;

import com.repocheckup.model.Finding;
import com.repocheckup.service.ScanContext;

import java.util.List;

public interface Rule {

    String id();

    String category();

    List<Finding> apply(ScanContext ctx);
}
