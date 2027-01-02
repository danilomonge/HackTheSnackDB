package de.pecus.api.services.usuarios.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import de.pecus.api.util.PageRequests;
import de.pecus.api.util.SearchText;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import de.pecus.api.constant.DataConstants;
import de.pecus.api.entities.SubstanceDO;
import de.pecus.api.error.FuncionesBusinessError;
import de.pecus.api.repositories.usuarios.SubstanceRepository;
import de.pecus.api.services.usuarios.SubstanceService;
import de.pecus.api.util.ResponseUtil;
import de.pecus.api.auth.CurrentUser;
import de.pecus.api.util.ServiceUtil;
import de.pecus.api.util.StringUtil;
import de.pecus.api.util.ValidatorUtil;
import de.pecus.api.vo.RequestVO;
import de.pecus.api.vo.ResponseVO;
import de.pecus.api.vo.substance.CreateSubstanceRequestVO;
import de.pecus.api.vo.substance.FindDetailSubstanceRequestVO;
import de.pecus.api.vo.substance.FindDetailSubstanceResponseVO;
import de.pecus.api.vo.substance.FindListSubstanceRequestVO;
import de.pecus.api.vo.substance.FindListSubstanceResponseVO;

/**
 * Clase de logica de negocio para administracion de substancees
 * 
 * @author Proa
 *
 */
@Service
@Transactional
public class SubstanceServiceImpl implements SubstanceService {

	private static final Set<String> SORTABLE = Set.of("id", "name", "description");

	@Autowired
	private SubstanceRepository substanceRepository;


	/**
	 * Crea un nuevo registro de substance
	 * 
	 * @param request Objeto con parametros de entrada de substance
	 * 
	 * @return Id generado
	 */
	public ResponseVO<Long> create(RequestVO<CreateSubstanceRequestVO> request) {

		// Declarar variables
		ResponseVO<Long> response = new ResponseVO<>();
		
			// Validar los parametros de entrada
			if (validateParametersCreate(request, response)) {
		
				// Preparar los datos para actualizar la BB.DD.
				SubstanceDO substanceDO = new SubstanceDO();
				

				substanceDO.setName(request.getParameters().getName());
				substanceDO.setDescription(request.getParameters().getDescription());
				
				// Actualizar los parametros de auditoria
				ServiceUtil.setAuditFields(substanceDO, request.getToken());

				// Insertar el registro
				substanceDO = substanceRepository.saveAndFlush(substanceDO);

				// Regresar la respuesta correcta y el objeto a regresar
				response.setSuccess(true);
				response.setData(substanceDO.getId());
				
			}
		return response;
	}


	/**
	 * Consulta un substance por Identificador unico
	 * 
	 * @return Objeto VO con los datos encontrados
	 * @param Id      Identificador del registro a buscar
	 * 
	 * @param request Objeto con los datos de busqueda
	 */
	public ResponseVO<FindDetailSubstanceResponseVO> findDetail(RequestVO<FindDetailSubstanceRequestVO> request) {

		// declaracion de varables
		ResponseVO<FindDetailSubstanceResponseVO> response = new ResponseVO<>();
		FindDetailSubstanceResponseVO salida = new FindDetailSubstanceResponseVO();
		
		// validar que se cumplen las condiciones para realizar la consulta
		if (validateParametersFindDetail(request, response)) {

			SubstanceDO substanceDO = this.exists(request.getParameters().getId(), request.getParameters().getName());

			if (ValidatorUtil.isNull(substanceDO)) {
				ResponseUtil.addError(request, response, FuncionesBusinessError.NOT_FOUND_ERROR, request);
			} else {
				salida.setId(substanceDO.getId());
				salida.setName(substanceDO.getName());
				salida.setDescription(substanceDO.getDescription());

				response.setData(salida);
				// regresar la respuesta correcta con los registros obtenidos.
				response.setSuccess(true);
			}
				
		}
			
		return response;
	}



	
	/**
	 * Consulta la base de datos en base a varios parametros
	 * 
	 * @return ReponseVO con los datos encontrados
	 * 
	 * @param request Objeto con parametros de entrada de banner
	 */
	public ResponseVO<List<FindListSubstanceResponseVO>> findList(RequestVO<FindListSubstanceRequestVO> request) {

		// declaracion de varables
		ResponseVO<List<FindListSubstanceResponseVO>> response = new ResponseVO<>();
		
		Page<SubstanceDO> listaSubstance = null;
		
		if (request.getParameters() != null) {

			Pageable pageable = PageRequests.of(request.getPage(), request.getSize(), request.getOrderBy(),
					request.getOrderType(), SORTABLE);

			// ejecucion de la busqueda por el parametro recibido
			listaSubstance = substanceRepository.findList(SearchText.fold(request.getParameters().getName()), CurrentUser.id(), pageable);

			// An empty result is a valid answer: success with an empty list.
			// Regresar la respuesta correcta con los registros obtenidos.
			response.setSuccess(true);
			response.setTotalRows(listaSubstance.getTotalElements());
			response.setData(transformListDO(listaSubstance.getContent()));
		}
		return response;
	}
	

	
	/*******************************************************************************************************
	 * 
	 * FIN METODOS PUBLICOS
	 * 
	 *******************************************************************************************************/

	/*******************************************************************************************************
	 * 
	 * METODOS VALIDACION
	 * 
	 *******************************************************************************************************/

	/**
	 * Valida que los parametros para la operacion de insercion sean correctos
	 * 
	 * @param request  Objeto con los parametros de entrada
	 * @param response Respuesta donde se agregan los errores
	 * @return true si todos los parametros son correctos
	 */
	private boolean validateParametersCreate(RequestVO<CreateSubstanceRequestVO> request, ResponseVO<Long> response) {
		
		// Obtener los parametros de entrada
		CreateSubstanceRequestVO parameters = request.getParameters();

		// Validaciones de campos obligatorios
		if (StringUtil.isNullOrEmpty(SearchText.canonicalName(parameters.getName()))) {
			ResponseUtil.addError(request, response, 
					FuncionesBusinessError.REQUIRED_ID_NOMBRE_ERROR, request);
		} else {
			parameters.setName(SearchText.canonicalName(parameters.getName()));

				SubstanceDO registroB = this.exists(null,parameters.getName());
				
				if (!ValidatorUtil.isNull(registroB)) {
					ResponseUtil.addError(request, response, 
							FuncionesBusinessError.DUPLICATED_ERROR, request);					
			}
		}
		
		// Validaciones de campos obligatorios
		if (StringUtil.isNullOrEmpty(parameters.getDescription())) {
			ResponseUtil.addError(request, response, FuncionesBusinessError.REQUIRED_DESCRIPCION_ERROR,request);
		} else {
			// Validacion de tamano
			parameters.setDescription(StringUtil.substring(parameters.getDescription().replace("\u0000", ""), DataConstants.MAX_SIZE_ID_NOMBRE));
		}
		
				
		// Regresar el resultado de la validacion
		return ValidatorUtil.isSuccessfulResponse(response);
	}



	/**
	 * Valida que los parametros para la operacion de consulta por nombre sean
	 * correctos
	 * 
	 * @param Id Identificador del registro a buscar
	 * @return true si el nombre no esta vacio
	 * 
	 * @param request  Objeto con los parametros a valida
	 * @param response Respuesta donde se agregan los errores
	 */
	private boolean validateParametersFindDetail(RequestVO<FindDetailSubstanceRequestVO> request, ResponseVO<FindDetailSubstanceResponseVO> response) {

		// Recuperar los parametros de entrada
		FindDetailSubstanceRequestVO parameters = request.getParameters();

		// validar que el campo obligatorio
		if (ValidatorUtil.isNullOrZero(parameters.getId())) {
			
			//Buscar por criterio: Name
			if (ValidatorUtil.isNullOrEmpty(parameters.getName())) {
				ResponseUtil.addError(request, response, FuncionesBusinessError.REQUIRED_ID_ERROR);
			} 
		}
		
		return ValidatorUtil.isSuccessfulResponse(response);
	}




	/**
	 * Obtiene una lista de objetos substanceVO a partir de una lista de DO
	 * 
	 * @return Lista VO para retorno de resultados
	 * 
	 * @param listaSubstance a transformar
	 */
	private List<FindListSubstanceResponseVO> transformListDO(List<SubstanceDO> listaSubstance) {

		// Declarar variables
		List<FindListSubstanceResponseVO> listaSubstanceVO = new ArrayList<>();

		// recorrer el objeto origen
		for (SubstanceDO substanceDO : listaSubstance) {
			// Se hace la declaracion de variables necesarias
			FindListSubstanceResponseVO substanceVO = new FindListSubstanceResponseVO();
			
			substanceVO.setId(substanceDO.getId());
			substanceVO.setName(substanceDO.getName());
			substanceVO.setDescription(substanceDO.getDescription());
			
			listaSubstanceVO.add(substanceVO);
		}

		return listaSubstanceVO;
	}
	


	/*************************************************************************
	 * Metodo que busca un registro por su id, name
	 * Regresa el objeto de la base de datos o una excepcion con el error
	 * 
	 *************************************************************************/
	public SubstanceDO exists(Long id, String name){

		SubstanceDO registro = null;
		try {
			//Validacion de datos de entrada
			if (ValidatorUtil.isNullOrZero(id)) {
				if (ValidatorUtil.isNullOrEmpty(name)) {
					registro = null;
				} else {
					//Buscamos por nombre
					// Names are stored upper-case: match regardless of case and surrounding spaces.
					registro = substanceRepository.findByName(SearchText.canonicalName(name));
				}
			} else {
				//Consulta
				registro = substanceRepository.findById(id);
			}
			//Validacion de existencia
			if (ValidatorUtil.isNull(registro)) {
				//Genera error
				registro = null;
			}
		} catch (Exception e) {
			registro = null;
		}
		
		return registro;
	}	

	
	
}
