package io.github.jasondorjeshort.dystopo.routing

/**
 * T578d: whether what a plan's search needs next fits the heap ([JoinedRouter.fits]), asked at the moment it is needed. One for a whole
 * plan, however many times it searches.
 *
 * [free]: the heap's bytes not in use, where garbage counts as used. So too little of it is no answer yet: then [collect] is run and
 * [free] read again; its argument is true the first time only, when the caches are to be dropped too. What is granted after that is
 * counted, so garbage made since does not call for a collection at each question; and after [MOST_COLLECTIONS] in one plan that count
 * alone decides, so that a plan near the end of the heap ends and does not crawl. [given]: a number to hold each question against in
 * place of the heap (a test's), or null.
 *
 * [KEEP_FREE_BYTES] stay free, for the other threads. Pure; one thread at a time.
 */
class PlanHeap(private val free: () -> Long, private val collect: (first: Boolean) -> Unit, private val given: () -> Long? = { null }) {
    /** What is surely still to be had since the last collection; 0 or less: not known. */
    private var left = 0L
    private var questions = 0
    private var collections = 0
    private var refused: Long? = null
    private var freeThen: Long? = null

    fun fits(bytes: Long): Boolean {
        questions++
        val fits = given()?.let { bytes <= it } ?: inHeap(bytes)
        refused = if (fits) null else bytes
        return fits
    }

    private fun inHeap(bytes: Long): Boolean {
        if (left < bytes && free() - bytes < KEEP_FREE_BYTES) {
            if (collections == MOST_COLLECTIONS) return false
            collect(collections++ == 0)
            val now = free()
            freeThen = now
            left = now - KEEP_FREE_BYTES
            if (left < bytes) return false
        }
        left -= bytes
        return true
    }

    /** [collections] so far, the heap's bytes free after the last one, and what was asked for last and refused. */
    fun json(): Map<String, Any?> = linkedMapOf("questions" to questions, "collections" to collections, "freeBytes" to freeThen, "refusedBytes" to refused)

    companion object {
        const val KEEP_FREE_BYTES = 24L shl 20

        /**
         * Two for each search of a plan, and a few more: 13 at most, the first, 2 on what came, 8 rounds, 2 on newer and changed pieces. T578e: two and
         * not one, as a piece of the end's map that is looked at and let go is granted too, and once more if the search comes to it.
         */
        const val MOST_COLLECTIONS = 32
    }
}
