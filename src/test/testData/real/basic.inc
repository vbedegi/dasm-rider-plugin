; BASIC line "10 SYS 4109": RUN starts the program right after it, at $100d.

        org $1001
        dc.w basic_end          ; next BASIC line
        dc.w 10                 ; line number
        dc.b $9e, "4109", 0     ; SYS 4109
basic_end:
        dc.w 0                  ; end of the BASIC program
