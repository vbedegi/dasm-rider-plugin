package org.dasm.psi

import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiNameIdentifierOwner

/** A definition that can be navigated to, found and renamed: a label/constant or a macro name. */
interface DasmNamedElement : PsiNameIdentifierOwner, NavigatablePsiElement
