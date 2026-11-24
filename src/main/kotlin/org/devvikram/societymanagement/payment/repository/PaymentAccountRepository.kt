package org.devvikram.societymanagement.payment.repository

import org.devvikram.societymanagement.payment.model.PaymentAccount
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface PaymentAccountRepository {
    fun save(account: PaymentAccount): PaymentAccount
    fun findBySociety(societyId: Long): PaymentAccount?
    fun findByRazorpayAccountId(accountId: String): PaymentAccount?
    fun findByProductId(productId: String): PaymentAccount?
    fun findAll(): List<PaymentAccount>
}

interface PaymentAccountJpaRepository : JpaRepository<PaymentAccount, Long> {
    fun findBySocietyId(societyId: Long): PaymentAccount?
    fun findByRazorpayAccountId(accountId: String): PaymentAccount?
    fun findByProductId(productId: String): PaymentAccount?
}

@Repository
class PaymentAccountRepositoryImpl(private val jpa: PaymentAccountJpaRepository) : PaymentAccountRepository {
    // Flushed at once: each Razorpay id must be kept even if a later step fails.
    override fun save(account: PaymentAccount): PaymentAccount = jpa.saveAndFlush(account)
    override fun findBySociety(societyId: Long): PaymentAccount? = jpa.findBySocietyId(societyId)
    override fun findByRazorpayAccountId(accountId: String): PaymentAccount? = jpa.findByRazorpayAccountId(accountId)
    override fun findByProductId(productId: String): PaymentAccount? = jpa.findByProductId(productId)
    override fun findAll(): List<PaymentAccount> = jpa.findAll()
}
