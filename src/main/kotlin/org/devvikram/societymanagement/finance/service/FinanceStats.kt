package org.devvikram.societymanagement.finance.service

import org.devvikram.societymanagement.finance.model.AccountType
import org.devvikram.societymanagement.finance.repository.AccountRepository
import org.devvikram.societymanagement.finance.repository.VoucherRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

// Income and expenditure for one month, from the vouchers in the books (posted and void, so a void and
// its reversal cancel out), the same totals the income and expenditure report uses.
data class MonthIncomeExpenditure(val month: YearMonth, val income: BigDecimal, val expenditure: BigDecimal)

data class AccountAmount(val accountId: Long, val name: String, val amount: BigDecimal)

// Series for the Stats page (reporting); reads only, the caller checks FINANCE.REPORT.VIEW.
@Service
@Transactional(readOnly = true)
class FinanceStats(
    private val accountRepository: AccountRepository,
    private val voucherRepository: VoucherRepository,
) {

    // One entry per month from `from` to `to`, zeros where nothing was booked.
    fun incomeExpenditureByMonth(societyId: Long, from: YearMonth, to: YearMonth): List<MonthIncomeExpenditure> {
        val types = accountRepository.findBySocietyId(societyId).associate { it.id!! to it.type }
        return months(from, to).map { month ->
            var income = ZERO
            var expenditure = ZERO
            voucherRepository.totalsByAccountBetween(societyId, month.atDay(1), month.atEndOfMonth()).forEach { t ->
                when (types[t.accountId]) {
                    AccountType.INCOME -> income += AccountType.INCOME.natural(t.debit, t.credit)
                    AccountType.EXPENSE -> expenditure += AccountType.EXPENSE.natural(t.debit, t.credit)
                    else -> Unit
                }
            }
            MonthIncomeExpenditure(month, income.setScale(2), expenditure.setScale(2))
        }
    }

    // Expense accounts with a non-zero total over [from, to], largest first.
    fun expensesByAccount(societyId: Long, from: LocalDate, to: LocalDate): List<AccountAmount> {
        val accounts = accountRepository.findBySocietyId(societyId).filter { it.type == AccountType.EXPENSE }.associateBy { it.id!! }
        return voucherRepository.totalsByAccountBetween(societyId, from, to)
            .mapNotNull { t ->
                val account = accounts[t.accountId] ?: return@mapNotNull null
                AccountAmount(t.accountId, account.name, AccountType.EXPENSE.natural(t.debit, t.credit).setScale(2))
            }
            .filter { it.amount.signum() != 0 }
            .sortedByDescending { it.amount }
    }

    private fun months(from: YearMonth, to: YearMonth): List<YearMonth> =
        generateSequence(from) { it.plusMonths(1) }.takeWhile { !it.isAfter(to) }.toList()

    private companion object {
        val ZERO: BigDecimal = BigDecimal.ZERO.setScale(2)
    }
}
