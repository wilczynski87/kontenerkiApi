package com.kontenery.service

import com.kontenery.data.dto.DuplicateCorrectionReport
import kotlinx.datetime.LocalDate

interface DuplicateInvoiceCorrectionService {
    /**
     * For each client and month, keeps the earliest identical periodic document
     * and issues a KSeF zeroing correction for every later VAT copy.
     * Identical bills are removed, because a bill is not sent to KSeF.
     */
    suspend fun correctDuplicates(period: LocalDate): DuplicateCorrectionReport
}
