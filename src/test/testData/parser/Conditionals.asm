        ifconst DEBUG
        brk
        else
        ifnconst RELEASE
        nop
        eif
        endif
        if demo == 0
        rts
        endif
