package cumulo.ui.components

/** Selections never retain IDs that have disappeared after a successful data operation. */
internal fun <T> retainedSelection(present: Set<T>, selected: Set<T>): Set<T> = selected.intersect(present)

/** Inversion uses the current visible universe, including IDs absent from a stale selection. */
internal fun <T> invertedSelection(present: Set<T>, selected: Set<T>): Set<T> = present - selected
