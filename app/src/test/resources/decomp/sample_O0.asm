@@ _start 0x10e0
10e0	f30f1efa	endbr64	
10e4	31ed	xor	ebp, ebp
10e6	4989d1	mov	r9, rdx
10e9	5e	pop	rsi
10ea	4889e2	mov	rdx, rsp
10ed	4883e4f0	and	rsp, 0xfffffffffffffff0
10f1	50	push	rax
10f2	54	push	rsp
10f3	4531c0	xor	r8d, r8d
10f6	31c9	xor	ecx, ecx
10f8	488d3dcb040000	lea	rdi, [rip + 0x4cb]
10ff	ff15d32e0000	call	qword ptr [rip + 0x2ed3]
1105	f4	hlt	
@@ add 0x11c9
11c9	f30f1efa	endbr64	
11cd	55	push	rbp
11ce	4889e5	mov	rbp, rsp
11d1	897dfc	mov	dword ptr [rbp - 4], edi
11d4	8975f8	mov	dword ptr [rbp - 8], esi
11d7	8b55fc	mov	edx, dword ptr [rbp - 4]
11da	8b45f8	mov	eax, dword ptr [rbp - 8]
11dd	01d0	add	eax, edx
11df	5d	pop	rbp
11e0	c3	ret	
@@ max3 0x11e1
11e1	f30f1efa	endbr64	
11e5	55	push	rbp
11e6	4889e5	mov	rbp, rsp
11e9	897dec	mov	dword ptr [rbp - 0x14], edi
11ec	8975e8	mov	dword ptr [rbp - 0x18], esi
11ef	8955e4	mov	dword ptr [rbp - 0x1c], edx
11f2	8b45ec	mov	eax, dword ptr [rbp - 0x14]
11f5	8945fc	mov	dword ptr [rbp - 4], eax
11f8	8b45e8	mov	eax, dword ptr [rbp - 0x18]
11fb	3b45fc	cmp	eax, dword ptr [rbp - 4]
11fe	7e06	jle	0x1206
1200	8b45e8	mov	eax, dword ptr [rbp - 0x18]
1203	8945fc	mov	dword ptr [rbp - 4], eax
1206	8b45e4	mov	eax, dword ptr [rbp - 0x1c]
1209	3b45fc	cmp	eax, dword ptr [rbp - 4]
120c	7e06	jle	0x1214
120e	8b45e4	mov	eax, dword ptr [rbp - 0x1c]
1211	8945fc	mov	dword ptr [rbp - 4], eax
1214	8b45fc	mov	eax, dword ptr [rbp - 4]
1217	5d	pop	rbp
1218	c3	ret	
@@ sum_to 0x1219
1219	f30f1efa	endbr64	
121d	55	push	rbp
121e	4889e5	mov	rbp, rsp
1221	897dec	mov	dword ptr [rbp - 0x14], edi
1224	c745f800000000	mov	dword ptr [rbp - 8], 0
122b	c745fc01000000	mov	dword ptr [rbp - 4], 1
1232	eb0a	jmp	0x123e
1234	8b45fc	mov	eax, dword ptr [rbp - 4]
1237	0145f8	add	dword ptr [rbp - 8], eax
123a	8345fc01	add	dword ptr [rbp - 4], 1
123e	8b45fc	mov	eax, dword ptr [rbp - 4]
1241	3b45ec	cmp	eax, dword ptr [rbp - 0x14]
1244	7eee	jle	0x1234
1246	8b45f8	mov	eax, dword ptr [rbp - 8]
1249	5d	pop	rbp
124a	c3	ret	
@@ fact 0x124b
124b	f30f1efa	endbr64	
124f	55	push	rbp
1250	4889e5	mov	rbp, rsp
1253	4883ec10	sub	rsp, 0x10
1257	897dfc	mov	dword ptr [rbp - 4], edi
125a	837dfc01	cmp	dword ptr [rbp - 4], 1
125e	7f07	jg	0x1267
1260	b801000000	mov	eax, 1
1265	eb11	jmp	0x1278
1267	8b45fc	mov	eax, dword ptr [rbp - 4]
126a	83e801	sub	eax, 1
126d	89c7	mov	edi, eax
126f	e8d7ffffff	call	0x124b
1274	0faf45fc	imul	eax, dword ptr [rbp - 4]
1278	c9	leave	
1279	c3	ret	
@@ collatz 0x127a
127a	f30f1efa	endbr64	
127e	55	push	rbp
127f	4889e5	mov	rbp, rsp
1282	897dec	mov	dword ptr [rbp - 0x14], edi
1285	c745fc00000000	mov	dword ptr [rbp - 4], 0
128c	eb22	jmp	0x12b0
128e	8b45ec	mov	eax, dword ptr [rbp - 0x14]
1291	83e001	and	eax, 1
1294	85c0	test	eax, eax
1296	7411	je	0x12a9
1298	8b55ec	mov	edx, dword ptr [rbp - 0x14]
129b	89d0	mov	eax, edx
129d	01c0	add	eax, eax
129f	01d0	add	eax, edx
12a1	83c001	add	eax, 1
12a4	8945ec	mov	dword ptr [rbp - 0x14], eax
12a7	eb03	jmp	0x12ac
12a9	d16dec	shr	dword ptr [rbp - 0x14], 1
12ac	8345fc01	add	dword ptr [rbp - 4], 1
12b0	837dec01	cmp	dword ptr [rbp - 0x14], 1
12b4	75d8	jne	0x128e
12b6	8b45fc	mov	eax, dword ptr [rbp - 4]
12b9	5d	pop	rbp
12ba	c3	ret	
@@ my_strlen 0x12bb
12bb	f30f1efa	endbr64	
12bf	55	push	rbp
12c0	4889e5	mov	rbp, rsp
12c3	48897de8	mov	qword ptr [rbp - 0x18], rdi
12c7	48c745f800000000	mov	qword ptr [rbp - 8], 0
12cf	eb05	jmp	0x12d6
12d1	488345f801	add	qword ptr [rbp - 8], 1
12d6	488b55e8	mov	rdx, qword ptr [rbp - 0x18]
12da	488b45f8	mov	rax, qword ptr [rbp - 8]
12de	4801d0	add	rax, rdx
12e1	0fb600	movzx	eax, byte ptr [rax]
12e4	84c0	test	al, al
12e6	75e9	jne	0x12d1
12e8	488b45f8	mov	rax, qword ptr [rbp - 8]
12ec	5d	pop	rbp
12ed	c3	ret	
@@ greet 0x12ee
12ee	f30f1efa	endbr64	
12f2	55	push	rbp
12f3	4889e5	mov	rbp, rsp
12f6	4883ec10	sub	rsp, 0x10
12fa	48897df8	mov	qword ptr [rbp - 8], rdi
12fe	488b45f8	mov	rax, qword ptr [rbp - 8]
1302	4889c6	mov	rsi, rax
1305	488d05f80c0000	lea	rax, [rip + 0xcf8]
130c	4889c7	mov	rdi, rax
130f	b800000000	mov	eax, 0
1314	e8b7fdffff	call	0x10d0
1319	90	nop	
131a	c9	leave	
131b	c3	ret	
@@ classify 0x131c
131c	f30f1efa	endbr64	
1320	55	push	rbp
1321	4889e5	mov	rbp, rsp
1324	897dfc	mov	dword ptr [rbp - 4], edi
1327	837dfc00	cmp	dword ptr [rbp - 4], 0
132b	7907	jns	0x1334
132d	b8ffffffff	mov	eax, 0xffffffff
1332	eb1f	jmp	0x1353
1334	837dfc00	cmp	dword ptr [rbp - 4], 0
1338	7507	jne	0x1341
133a	b800000000	mov	eax, 0
133f	eb12	jmp	0x1353
1341	837dfc64	cmp	dword ptr [rbp - 4], 0x64
1345	7e07	jle	0x134e
1347	b802000000	mov	eax, 2
134c	eb05	jmp	0x1353
134e	b801000000	mov	eax, 1
1353	5d	pop	rbp
1354	c3	ret	
@@ count_char 0x1355
1355	f30f1efa	endbr64	
1359	55	push	rbp
135a	4889e5	mov	rbp, rsp
135d	48897de8	mov	qword ptr [rbp - 0x18], rdi
1361	89f0	mov	eax, esi
1363	8845e4	mov	byte ptr [rbp - 0x1c], al
1366	c745fc00000000	mov	dword ptr [rbp - 4], 0
136d	eb15	jmp	0x1384
136f	488b45e8	mov	rax, qword ptr [rbp - 0x18]
1373	0fb600	movzx	eax, byte ptr [rax]
1376	3845e4	cmp	byte ptr [rbp - 0x1c], al
1379	7504	jne	0x137f
137b	8345fc01	add	dword ptr [rbp - 4], 1
137f	488345e801	add	qword ptr [rbp - 0x18], 1
1384	488b45e8	mov	rax, qword ptr [rbp - 0x18]
1388	0fb600	movzx	eax, byte ptr [rax]
138b	84c0	test	al, al
138d	75e0	jne	0x136f
138f	8b45fc	mov	eax, dword ptr [rbp - 4]
1392	5d	pop	rbp
1393	c3	ret	
@@ fill 0x1394
1394	f30f1efa	endbr64	
1398	55	push	rbp
1399	4889e5	mov	rbp, rsp
139c	48897de8	mov	qword ptr [rbp - 0x18], rdi
13a0	8975e4	mov	dword ptr [rbp - 0x1c], esi
13a3	c745fc00000000	mov	dword ptr [rbp - 4], 0
13aa	eb20	jmp	0x13cc
13ac	8b45fc	mov	eax, dword ptr [rbp - 4]
13af	4898	cdqe	
13b1	488d148500000000	lea	rdx, [rax*4]
13b9	488b45e8	mov	rax, qword ptr [rbp - 0x18]
13bd	4801c2	add	rdx, rax
13c0	8b45fc	mov	eax, dword ptr [rbp - 4]
13c3	0fafc0	imul	eax, eax
13c6	8902	mov	dword ptr [rdx], eax
13c8	8345fc01	add	dword ptr [rbp - 4], 1
13cc	8b45fc	mov	eax, dword ptr [rbp - 4]
13cf	3b45e4	cmp	eax, dword ptr [rbp - 0x1c]
13d2	7cd8	jl	0x13ac
13d4	90	nop	
13d5	90	nop	
13d6	5d	pop	rbp
13d7	c3	ret	
@@ use_buf 0x13d8
13d8	f30f1efa	endbr64	
13dc	55	push	rbp
13dd	4889e5	mov	rbp, rsp
13e0	4883ec40	sub	rsp, 0x40
13e4	48897dc8	mov	qword ptr [rbp - 0x38], rdi
13e8	64488b042528000000	mov	rax, qword ptr fs:[0x28]
13f1	488945f8	mov	qword ptr [rbp - 8], rax
13f5	31c0	xor	eax, eax
13f7	488b4dc8	mov	rcx, qword ptr [rbp - 0x38]
13fb	488d45d0	lea	rax, [rbp - 0x30]
13ff	ba1f000000	mov	edx, 0x1f
1404	4889ce	mov	rsi, rcx
1407	4889c7	mov	rdi, rax
140a	e881fcffff	call	0x1090
140f	c645ef00	mov	byte ptr [rbp - 0x11], 0
1413	488d45d0	lea	rax, [rbp - 0x30]
1417	4889c7	mov	rdi, rax
141a	e891fcffff	call	0x10b0
141f	488b55f8	mov	rdx, qword ptr [rbp - 8]
1423	64482b142528000000	sub	rdx, qword ptr fs:[0x28]
142c	7405	je	0x1433
142e	e88dfcffff	call	0x10c0
1433	c9	leave	
1434	c3	ret	
@@ divmod 0x1435
1435	f30f1efa	endbr64	
1439	55	push	rbp
143a	4889e5	mov	rbp, rsp
143d	897dfc	mov	dword ptr [rbp - 4], edi
1440	8975f8	mov	dword ptr [rbp - 8], esi
1443	837df800	cmp	dword ptr [rbp - 8], 0
1447	7507	jne	0x1450
1449	b8ffffffff	mov	eax, 0xffffffff
144e	eb14	jmp	0x1464
1450	8b45fc	mov	eax, dword ptr [rbp - 4]
1453	99	cdq	
1454	f77df8	idiv	dword ptr [rbp - 8]
1457	89c1	mov	ecx, eax
1459	8b45fc	mov	eax, dword ptr [rbp - 4]
145c	99	cdq	
145d	f77df8	idiv	dword ptr [rbp - 8]
1460	89d0	mov	eax, edx
1462	01c8	add	eax, ecx
1464	5d	pop	rbp
1465	c3	ret	
@@ dayval 0x1466
1466	f30f1efa	endbr64	
146a	55	push	rbp
146b	4889e5	mov	rbp, rsp
146e	897dfc	mov	dword ptr [rbp - 4], edi
1471	837dfc06	cmp	dword ptr [rbp - 4], 6
1475	774e	ja	0x14c5
1477	8b45fc	mov	eax, dword ptr [rbp - 4]
147a	488d148500000000	lea	rdx, [rax*4]
1482	488d05870b0000	lea	rax, [rip + 0xb87]
1489	8b0402	mov	eax, dword ptr [rdx + rax]
148c	4898	cdqe	
148e	488d157b0b0000	lea	rdx, [rip + 0xb7b]
1495	4801d0	add	rax, rdx
1498	3effe0	notrack jmp	rax
149b	b80a000000	mov	eax, 0xa
14a0	eb28	jmp	0x14ca
14a2	b819000000	mov	eax, 0x19
14a7	eb21	jmp	0x14ca
14a9	b807000000	mov	eax, 7
14ae	eb1a	jmp	0x14ca
14b0	b863000000	mov	eax, 0x63
14b5	eb13	jmp	0x14ca
14b7	b803000000	mov	eax, 3
14bc	eb0c	jmp	0x14ca
14be	b80e000000	mov	eax, 0xe
14c3	eb05	jmp	0x14ca
14c5	b8ffffffff	mov	eax, 0xffffffff
14ca	5d	pop	rbp
14cb	c3	ret	
@@ name_of 0x14cc
14cc	f30f1efa	endbr64	
14d0	55	push	rbp
14d1	4889e5	mov	rbp, rsp
14d4	897dfc	mov	dword ptr [rbp - 4], edi
14d7	837dfc04	cmp	dword ptr [rbp - 4], 4
14db	7751	ja	0x152e
14dd	8b45fc	mov	eax, dword ptr [rbp - 4]
14e0	488d148500000000	lea	rdx, [rax*4]
14e8	488d055d0b0000	lea	rax, [rip + 0xb5d]
14ef	8b0402	mov	eax, dword ptr [rdx + rax]
14f2	4898	cdqe	
14f4	488d15510b0000	lea	rdx, [rip + 0xb51]
14fb	4801d0	add	rax, rdx
14fe	3effe0	notrack jmp	rax
1501	488d05240b0000	lea	rax, [rip + 0xb24]
1508	eb2b	jmp	0x1535
150a	488d05200b0000	lea	rax, [rip + 0xb20]
1511	eb22	jmp	0x1535
1513	488d051b0b0000	lea	rax, [rip + 0xb1b]
151a	eb19	jmp	0x1535
151c	488d05160b0000	lea	rax, [rip + 0xb16]
1523	eb10	jmp	0x1535
1525	488d05130b0000	lea	rax, [rip + 0xb13]
152c	eb07	jmp	0x1535
152e	488d050f0b0000	lea	rax, [rip + 0xb0f]
1535	5d	pop	rbp
1536	c3	ret	
@@ vm_run 0x1537
1537	f30f1efa	endbr64	
153b	55	push	rbp
153c	4889e5	mov	rbp, rsp
153f	48897de8	mov	qword ptr [rbp - 0x18], rdi
1543	8975e4	mov	dword ptr [rbp - 0x1c], esi
1546	c745f800000000	mov	dword ptr [rbp - 8], 0
154d	c745fc00000000	mov	dword ptr [rbp - 4], 0
1554	eb67	jmp	0x15bd
1556	8b45fc	mov	eax, dword ptr [rbp - 4]
1559	4863d0	movsxd	rdx, eax
155c	488b45e8	mov	rax, qword ptr [rbp - 0x18]
1560	4801d0	add	rax, rdx
1563	0fb600	movzx	eax, byte ptr [rax]
1566	0fb6c0	movzx	eax, al
1569	83f805	cmp	eax, 5
156c	7744	ja	0x15b2
156e	89c0	mov	eax, eax
1570	488d148500000000	lea	rdx, [rax*4]
1578	488d05e10a0000	lea	rax, [rip + 0xae1]
157f	8b0402	mov	eax, dword ptr [rdx + rax]
1582	4898	cdqe	
1584	488d15d50a0000	lea	rdx, [rip + 0xad5]
158b	4801d0	add	rax, rdx
158e	3effe0	notrack jmp	rax
1591	8345f801	add	dword ptr [rbp - 8], 1
1595	eb22	jmp	0x15b9
1597	836df801	sub	dword ptr [rbp - 8], 1
159b	eb1c	jmp	0x15b9
159d	d165f8	shl	dword ptr [rbp - 8], 1
15a0	eb17	jmp	0x15b9
15a2	8375f855	xor	dword ptr [rbp - 8], 0x55
15a6	eb11	jmp	0x15b9
15a8	f75df8	neg	dword ptr [rbp - 8]
15ab	eb0c	jmp	0x15b9
15ad	d165f8	shl	dword ptr [rbp - 8], 1
15b0	eb07	jmp	0x15b9
15b2	8b45f8	mov	eax, dword ptr [rbp - 8]
15b5	f7d8	neg	eax
15b7	eb0f	jmp	0x15c8
15b9	8345fc01	add	dword ptr [rbp - 4], 1
15bd	8b45fc	mov	eax, dword ptr [rbp - 4]
15c0	3b45e4	cmp	eax, dword ptr [rbp - 0x1c]
15c3	7c91	jl	0x1556
15c5	8b45f8	mov	eax, dword ptr [rbp - 8]
15c8	5d	pop	rbp
15c9	c3	ret	
@@ main 0x15ca
15ca	f30f1efa	endbr64	
15ce	55	push	rbp
15cf	4889e5	mov	rbp, rsp
15d2	4154	push	r12
15d4	53	push	rbx
15d5	4883ec10	sub	rsp, 0x10
15d9	897dec	mov	dword ptr [rbp - 0x14], edi
15dc	488975e0	mov	qword ptr [rbp - 0x20], rsi
15e0	837dec01	cmp	dword ptr [rbp - 0x14], 1
15e4	7f19	jg	0x15ff
15e6	488d058b0a0000	lea	rax, [rip + 0xa8b]
15ed	4889c7	mov	rdi, rax
15f0	e8abfaffff	call	0x10a0
15f5	b801000000	mov	eax, 1
15fa	e998000000	jmp	0x1697
15ff	488b45e0	mov	rax, qword ptr [rbp - 0x20]
1603	4883c008	add	rax, 8
1607	488b00	mov	rax, qword ptr [rax]
160a	4889c7	mov	rdi, rax
160d	e8dcfcffff	call	0x12ee
1612	be03000000	mov	esi, 3
1617	bf02000000	mov	edi, 2
161c	e8a8fbffff	call	0x11c9
1621	4189c4	mov	r12d, eax
1624	bf05000000	mov	edi, 5
1629	e81dfcffff	call	0x124b
162e	89c3	mov	ebx, eax
1630	bf0a000000	mov	edi, 0xa
1635	e8dffbffff	call	0x1219
163a	4489e1	mov	ecx, r12d
163d	89da	mov	edx, ebx
163f	89c6	mov	esi, eax
1641	488d05430a0000	lea	rax, [rip + 0xa43]
1648	4889c7	mov	rdi, rax
164b	b800000000	mov	eax, 0
1650	e87bfaffff	call	0x10d0
1655	8b45ec	mov	eax, dword ptr [rbp - 0x14]
1658	89c7	mov	edi, eax
165a	e8bdfcffff	call	0x131c
165f	89c3	mov	ebx, eax
1661	bf1b000000	mov	edi, 0x1b
1666	e80ffcffff	call	0x127a
166b	89c1	mov	ecx, eax
166d	8b45ec	mov	eax, dword ptr [rbp - 0x14]
1670	89da	mov	edx, ebx
1672	89ce	mov	esi, ecx
1674	89c7	mov	edi, eax
1676	e866fbffff	call	0x11e1
167b	89c3	mov	ebx, eax
167d	488b45e0	mov	rax, qword ptr [rbp - 0x20]
1681	4883c008	add	rax, 8
1685	488b00	mov	rax, qword ptr [rax]
1688	be61000000	mov	esi, 0x61
168d	4889c7	mov	rdi, rax
1690	e8c0fcffff	call	0x1355
1695	01d8	add	eax, ebx
1697	4883c410	add	rsp, 0x10
169b	5b	pop	rbx
169c	415c	pop	r12
169e	5d	pop	rbp
169f	c3	ret	
