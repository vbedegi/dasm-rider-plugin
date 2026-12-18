package org.dasm.resolve

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import org.dasm.DasmFileType
import org.dasm.psi.DasmIncdirDirective
import org.dasm.psi.DasmIncludeDirective
import org.dasm.psi.impl.DasmFilePathMixin

/**
 * The INCLUDE graph of all dasm files in the project.
 *
 * dasm resolves INCLUDE/INCBIN paths against its working directory (usually the main file's folder), then
 * against the INCDIR list, which is global for the whole run. Without knowing the main file, a path is tried
 * against the including file's folder and the folders of every file that (transitively) includes it, then
 * against every INCDIR of the files assembled together. Resolving and finding includers depend on each other,
 * so the edges are rebuilt in rounds until they stop changing. Cycles are fine: traversals keep a visited set.
 *
 * Holds only VirtualFiles and strings (no PSI); rebuilt after any PSI change.
 */
class DasmIncludeGraph private constructor(
    private val rawIncludes: Map<VirtualFile, List<String>>,
    private val rawIncdirs: Map<VirtualFile, List<String>>,
) {
    private var includes: Map<VirtualFile, Set<VirtualFile>> = emptyMap()
    private var includedBy: Map<VirtualFile, Set<VirtualFile>> = emptyMap()

    init {
        for (round in 1..MAX_ROUNDS) {
            val next = mutableMapOf<VirtualFile, MutableSet<VirtualFile>>()
            for ((file, paths) in rawIncludes) {
                for (path in paths) {
                    val target = resolve(file, path, directory = false) ?: continue
                    if (target != file) next.getOrPut(file) { mutableSetOf() }.add(target)
                }
            }
            if (next == includes) break
            includes = next
            includedBy = next.flatMap { (from, tos) -> tos.map { it to from } }
                .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        }
    }

    /** Resolves an INCLUDE/INCBIN (or, with [directory], INCDIR) path written in [file]. */
    fun resolve(file: VirtualFile, rawPath: String, directory: Boolean): VirtualFile? {
        val path = normalize(rawPath)
        if (path.isEmpty()) return null
        if (isAbsolute(path)) return LocalFileSystem.getInstance().findFileByPath(path)?.takeIf { it.isDirectory == directory }

        val bases = (listOf(file) + ancestors(file)).mapNotNull { it.parent }.distinct()
        for (base in bases) {
            base.findFileByRelativePath(path)?.takeIf { it.isDirectory == directory }?.let { return it }
        }
        if (directory) return null
        val incdirs = (assembly(file) + file).flatMap { rawIncdirs[it].orEmpty() }.distinct()
        for (dir in incdirs) {
            for (incdir in resolveDirectory(bases, dir)) {
                incdir.findFileByRelativePath(path)?.takeIf { !it.isDirectory }?.let { return it }
            }
        }
        return null
    }

    private fun resolveDirectory(bases: List<VirtualFile>, rawDir: String): List<VirtualFile> {
        val dir = normalize(rawDir)
        if (dir.isEmpty()) return emptyList()
        if (isAbsolute(dir)) return listOfNotNull(LocalFileSystem.getInstance().findFileByPath(dir)?.takeIf { it.isDirectory })
        return bases.mapNotNull { base -> base.findFileByRelativePath(dir)?.takeIf { it.isDirectory } }
    }

    /** Files that include [file], directly or transitively. */
    fun ancestors(file: VirtualFile): Set<VirtualFile> = reach(file) { includedBy[it] }

    /** Files included by [file], directly or transitively. */
    fun descendants(file: VirtualFile): Set<VirtualFile> = reach(file) { includes[it] }

    /**
     * Files assembled together with [file] (without [file] itself): the main files above it (files that
     * nobody includes) and everything they include. Two programs sharing an include stay separate.
     * In a pure include cycle with no main file, the whole connected group is used.
     */
    fun assembly(file: VirtualFile): Set<VirtualFile> {
        val candidates = ancestors(file) + file
        val roots = candidates.filter { includedBy[it].isNullOrEmpty() }
        val result = if (roots.isEmpty()) {
            candidates + candidates.flatMap { descendants(it) }
        } else {
            roots + roots.flatMap { descendants(it) }
        }
        return result.toSet() - file
    }

    private fun reach(start: VirtualFile, next: (VirtualFile) -> Set<VirtualFile>?): Set<VirtualFile> {
        val seen = linkedSetOf<VirtualFile>()
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            for (n in next(queue.removeFirst()).orEmpty()) {
                if (n != start && seen.add(n)) queue.add(n)
            }
        }
        return seen
    }

    companion object {
        private const val MAX_ROUNDS = 8
        private val KEY = Key.create<CachedValue<DasmIncludeGraph>>("dasm.include.graph")
        private val EMPTY = DasmIncludeGraph(emptyMap(), emptyMap())

        /** The project's include graph; empty (and not cached) while indexes are being built. */
        fun getInstance(project: Project): DasmIncludeGraph {
            if (DumbService.isDumb(project)) return EMPTY
            return CachedValuesManager.getManager(project).getCachedValue(project, KEY, {
                CachedValueProvider.Result.create(build(project), PsiModificationTracker.getInstance(project))
            }, false)
        }

        fun of(file: PsiFile): DasmIncludeGraph = getInstance(file.project)

        private fun build(project: Project): DasmIncludeGraph {
            val psiManager = PsiManager.getInstance(project)
            val includes = mutableMapOf<VirtualFile, List<String>>()
            val incdirs = mutableMapOf<VirtualFile, List<String>>()
            for (vf in FileTypeIndex.getFiles(DasmFileType, GlobalSearchScope.projectScope(project))) {
                val psi = psiManager.findFile(vf) ?: continue
                includes[vf] = pathsOf(psi, DasmIncludeDirective::class.java)
                incdirs[vf] = pathsOf(psi, DasmIncdirDirective::class.java)
            }
            return DasmIncludeGraph(includes, incdirs)
        }

        private fun <T : PsiElement> pathsOf(file: PsiFile, type: Class<T>): List<String> =
            PsiTreeUtil.findChildrenOfType(file, type).mapNotNull {
                PsiTreeUtil.findChildOfType(it, DasmFilePathMixin::class.java)?.path
            }

        private fun normalize(path: String): String = path.trim().replace('\\', '/')

        private fun isAbsolute(path: String): Boolean =
            path.startsWith("/") || (path.length > 2 && path[1] == ':' && path[2] == '/')
    }
}
