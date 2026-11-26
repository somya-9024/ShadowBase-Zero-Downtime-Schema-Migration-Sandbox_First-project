package com.shadowbase.env;

import java.util.List;
import java.util.Map;

/** Primary key + column type names of one table as they currently exist in the shadow DB. */
public record TableMeta(List<String> primaryKey, Map<String, String> columnTypes) {}
