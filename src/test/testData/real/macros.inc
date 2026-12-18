; Macros shared by the sample programs.

        mac set16               ; {1} (word) = {2}
        lda #<[{2}]
        sta {1}
        lda #>[{2}]
        sta {1}+1
        endm

        mac add16               ; {1} (word) += {2} (a constant)
        clc
        lda {1}
        adc #<[{2}]
        sta {1}
        if {2} > 255
        lda {1}+1
        adc #>[{2}]
        sta {1}+1
        else
        bcc .done
        inc {1}+1
.done
        endif
        endm

        mac pushregs            ; saves A, X and Y
        sta save_a
        stx save_x
        sty save_y
        endm

        mac popregs
        ldy save_y
        ldx save_x
        lda save_a
        endm
