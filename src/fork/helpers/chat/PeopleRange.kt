package desu.inugram.helpers.chat

// entiny: the same anchor rules as message range selection, for any list of people: selected rows are anchors, the rows between them are filled or flipped
object PeopleRange {
    private fun anchors(ids: List<Long>, selected: Set<Long>): List<Int> = ids.indices.filter { ids[it] in selected }

    fun spanGap(ids: List<Long>, selected: Set<Long>): Int {
        val a = anchors(ids, selected)
        if (a.size < 2) return 0
        return (a.first()..a.last()).count { ids[it] !in selected }
    }

    fun canPairs(ids: List<Long>, selected: Set<Long>): Boolean = anchors(ids, selected).size >= 4

    fun span(ids: List<Long>, selected: MutableSet<Long>) {
        val a = anchors(ids, selected)
        if (a.size < 2) return
        for (i in a.first()..a.last()) selected.add(ids[i])
    }

    fun pairs(ids: List<Long>, selected: MutableSet<Long>) {
        val a = anchors(ids, selected)
        for (p in 0 until a.size / 2) for (i in a[p * 2]..a[p * 2 + 1]) selected.add(ids[i])
    }

    fun invert(ids: List<Long>, selected: MutableSet<Long>) {
        for (id in ids) if (!selected.remove(id)) selected.add(id)
    }
}
