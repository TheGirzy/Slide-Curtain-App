package nl.slide.local

/** Version 2-L QR encoding for the fixed-length, alphanumeric Matter onboarding payload. */
internal object MatterQr {
    private const val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"
    private const val side = 25
    private const val dataBytes = 34
    private const val checkBytes = 10

    fun encode(payload: String): Array<BooleanArray> {
        require(payload.startsWith("MT:") && payload.length <= 47 && payload.all { it in alphabet })
        val bits = mutableListOf<Int>()
        fun append(value: Int, count: Int) {
            for (shift in count - 1 downTo 0) bits.add((value shr shift) and 1)
        }
        append(2, 4)
        append(payload.length, 9)
        for (i in payload.indices step 2) {
            val first = alphabet.indexOf(payload[i])
            if (i + 1 < payload.length) append(first * 45 + alphabet.indexOf(payload[i + 1]), 11)
            else append(first, 6)
        }
        append(0, minOf(4, dataBytes * 8 - bits.size))
        append(0, (8 - bits.size % 8) % 8)
        val data = IntArray(dataBytes) { i ->
            if (i < bits.size / 8) bits.subList(i * 8, i * 8 + 8).fold(0) { value, bit -> value * 2 + bit }
            else if ((i - bits.size / 8) % 2 == 0) 0xec else 0x11
        }
        val stream = data + checksum(data)
        return (0..7).map { draw(stream, it) }.minBy(::penalty)
    }

    private fun draw(stream: IntArray, mask: Int): Array<BooleanArray> {
        val cells = Array(side) { BooleanArray(side) }
        val reserved = Array(side) { BooleanArray(side) }
        fun put(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until side && y in 0 until side) {
                cells[y][x] = dark
                reserved[y][x] = true
            }
        }
        for (i in 0 until side) {
            put(i, 6, i % 2 == 0)
            put(6, i, i % 2 == 0)
        }
        for ((x, y) in listOf(3 to 3, 21 to 3, 3 to 21)) {
            for (dy in -4..4) for (dx in -4..4) {
                val distance = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                put(x + dx, y + dy, distance != 2 && distance != 4)
            }
        }
        for (dy in -2..2) for (dx in -2..2) {
            put(18 + dx, 18 + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        }

        val formatData = 8 or mask
        var remainder = formatData
        repeat(10) { remainder = (remainder shl 1) xor ((remainder shr 9) * 0x537) }
        val formatWord = ((formatData shl 10) or remainder) xor 0x5412
        fun format(i: Int) = (formatWord shr i) and 1 != 0
        for (i in 0..5) put(8, i, format(i))
        put(8, 7, format(6))
        put(8, 8, format(7))
        put(7, 8, format(8))
        for (i in 9..14) put(14 - i, 8, format(i))
        for (i in 0..7) put(side - 1 - i, 8, format(i))
        for (i in 8..14) put(8, side - 15 + i, format(i))
        put(8, side - 8, true)

        var index = 0
        var right = side - 1
        var upwards = true
        while (right > 0) {
            if (right == 6) right--
            for (offset in 0 until side) {
                val y = if (upwards) side - 1 - offset else offset
                for (x in right downTo right - 1) if (!reserved[y][x]) {
                    val bit = index < stream.size * 8 && ((stream[index / 8] shr (7 - index % 8)) and 1 != 0)
                    cells[y][x] = bit xor masked(x, y, mask)
                    index++
                }
            }
            right -= 2
            upwards = !upwards
        }
        check(index == stream.size * 8 + 7)
        return cells
    }

    private fun masked(x: Int, y: Int, mask: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (x / 3 + y / 2) % 2 == 0
        5 -> x * y % 2 + x * y % 3 == 0
        6 -> (x * y % 2 + x * y % 3) % 2 == 0
        else -> ((x + y) % 2 + x * y % 3) % 2 == 0
    }

    private fun penalty(cells: Array<BooleanArray>): Int {
        fun linePenalty(line: BooleanArray): Int {
            var result = 0
            var run = 1
            for (i in 1 until side) {
                run = if (line[i] == line[i - 1]) run + 1 else 1
                if (run == 5) result += 3
                else if (run > 5) result++
            }
            var pattern = 0
            for (i in line.indices) {
                pattern = ((pattern shl 1) or if (line[i]) 1 else 0) and 0x7ff
                if (i >= 10 && (pattern == 0x05d || pattern == 0x5d0)) result += 40
            }
            return result
        }
        var result = 0
        var dark = 0
        for (i in 0 until side) {
            result += linePenalty(cells[i]) + linePenalty(BooleanArray(side) { cells[it][i] })
            for (j in 0 until side) {
                val color = cells[i][j]
                if (color) dark++
                if (i > 0 && j > 0 && cells[i - 1][j] == color && cells[i][j - 1] == color
                    && cells[i - 1][j - 1] == color) result += 3
            }
        }
        return result + kotlin.math.abs(dark * 20 - side * side * 10) / (side * side) * 10
    }

    private fun checksum(data: IntArray): IntArray {
        val divisor = IntArray(checkBytes).also { it[it.lastIndex] = 1 }
        var root = 1
        repeat(checkBytes) {
            for (j in divisor.indices) {
                divisor[j] = multiply(divisor[j], root)
                if (j < divisor.lastIndex) divisor[j] = divisor[j] xor divisor[j + 1]
            }
            root = multiply(root, 2)
        }
        val remainder = IntArray(checkBytes)
        for (value in data) {
            val factor = value xor remainder[0]
            for (j in remainder.indices) {
                val next = if (j == remainder.lastIndex) 0 else remainder[j + 1]
                remainder[j] = next xor multiply(divisor[j], factor)
            }
        }
        return remainder
    }

    private fun multiply(x: Int, y: Int): Int {
        var product = 0
        for (i in 7 downTo 0) {
            product = (product shl 1) xor ((product shr 7) * 0x11d)
            product = product xor (((y shr i) and 1) * x)
        }
        return product
    }
}
